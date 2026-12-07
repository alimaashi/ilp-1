package de.campusshop.cw1.system;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.function.Executable;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/*
 * S1-S3: system tests against the running Docker container.

 * Run with ./run_system_tests.sh, which builds the image, starts it on a
 * dynamic host port (like the auto-marker) and sets:
 *   SYSTEM_TEST_BASE_URL   e.g. http://localhost:49215
 *   SYSTEM_TEST_CONTAINER  container name, used to read the store file
 * Without SYSTEM_TEST_BASE_URL every test here is skipped, so a plain
 * `mvn test` (and CI without Docker) is unaffected.
 *
 * Every test uses fresh random partner/customer ids, so the tests do not
 * depend on each other or on what is already in the store.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SystemTest {

    private static String baseUrl;
    private static String containerName;
    private static String storeFileInContainer;

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    /** Reads JSON numbers as BigDecimal so totals are compared exactly. */
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    @BeforeAll
    static void requireRunningContainer() {
        baseUrl = System.getenv("SYSTEM_TEST_BASE_URL");
        containerName = System.getenv("SYSTEM_TEST_CONTAINER");
        String storeFile = System.getenv("SYSTEM_TEST_STORE_FILE");
        storeFileInContainer = storeFile != null ? storeFile : "/app/data/orders.json";

        assumeTrue(baseUrl != null && !baseUrl.isBlank(),
                "SYSTEM_TEST_BASE_URL not set - system tests skipped");
    }

    // helpers
    private record Response(int status, String body, long nanos) {
        JsonNode json() throws IOException {
            return JSON.readTree(body);
        }
    }

    private static Response send(HttpRequest request) throws IOException, InterruptedException {
        long start = System.nanoTime();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        long elapsed = System.nanoTime() - start;
        return new Response(response.statusCode(), response.body(), elapsed);
    }

    private static Response post(String path, String body) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build());
    }

    private static Response get(String path) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(URI.create(baseUrl + path)).GET().build());
    }

    private static Response delete(String path) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(URI.create(baseUrl + path)).DELETE().build());
    }

    private static String uuid() {
        return UUID.randomUUID().toString();
    }

    private static final String ONE_ITEM =
            "[{\"sku\":\"BOOK-1\",\"name\":\"Clean Code\",\"quantity\":1,\"unitPrice\":32.50}]";

    private static String orderJson(String partnerOrderId, String customerId, String itemsJson) {
        return """
                {
                    "partnerOrderId": "%s",
                    "buyer": { "id": "%s", "fullName": "Alex Customer", "email": "alex@example.com" },
                    "items": %s,
                    "sourceSystem": "system-test"
                }
                """.formatted(partnerOrderId, customerId, itemsJson);
    }

    private static int ordersForCustomer(String customerId) throws Exception {
        Response response = get("/orders/customer/" + customerId);
        assertThat(response.status()).isEqualTo(200);
        return response.json().size();
    }

    /** Reads the store file from inside the container (docker exec), or null if no container name was given. */
    private static JsonNode readStoreFileFromContainer() throws Exception {
        if (containerName == null || containerName.isBlank()) {
            System.out.println("[system-test] SYSTEM_TEST_CONTAINER not set - store file check skipped");
            return null;
        }
        Process process = new ProcessBuilder("docker", "exec", containerName, "cat", storeFileInContainer)
                .redirectErrorStream(true)
                .start();
        String content = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exitCode = process.waitFor();
        assertThat(exitCode).as("docker exec cat %s: %s", storeFileInContainer, content).isZero();
        return JSON.readTree(content); // throws if the file is not valid JSON
    }

    // S1 - round trip with floating-point-sensitive prices
    @Test
    @Order(1)
    void s1_roundTripWithFloatingPointSensitivePrices() throws Exception {
        String partnerOrderId = uuid();
        String customerId = uuid();

        // With double arithmetic 3 x 0.10 + 0.20 + 1.10 + 2.20 is not exactly 3.80, with BigDecimal it is.
        String items = """
                [
                  {"sku":"PEN","name":"Pen","quantity":3,"unitPrice":0.10},
                  {"sku":"CLIP","name":"Clip","quantity":1,"unitPrice":0.20},
                  {"sku":"NOTE","name":"Notebook","quantity":1,"unitPrice":1.10},
                  {"sku":"BAG","name":"Bag","quantity":1,"unitPrice":2.20}
                ]""";

        // import
        Response created = post("/partner-orders", orderJson(partnerOrderId, customerId, items));
        assertThat(created.status()).isEqualTo(201);
        JsonNode order = created.json();
        String orderId = order.get("orderId").asText();

        assertThat(UUID.fromString(orderId)).isNotNull();
        assertThat(order.get("externalOrderId").asText()).isEqualTo(partnerOrderId);
        assertThat(order.get("customerId").asText()).isEqualTo(customerId);
        assertThat(order.get("status").asText()).isEqualTo("IMPORTED");
        assertThat(order.get("totalAmount").decimalValue()).isEqualByComparingTo(new BigDecimal("3.80"));
        assertThat(order.get("createdAt").isTextual()).isTrue();
        assertThat(order.get("items")).hasSize(4);
        assertThat(order.get("items").get(0).get("unitPrice").decimalValue())
                .isEqualByComparingTo(new BigDecimal("0.10"));

        // list
        Response all = get("/orders");
        assertThat(all.status()).isEqualTo(200);
        List<String> allIds = new ArrayList<>();
        all.json().forEach(node -> allIds.add(node.get("orderId").asText()));
        assertThat(allIds).contains(orderId);

        // fetch
        Response fetched = get("/orders/" + orderId);
        assertThat(fetched.status()).isEqualTo(200);
        JsonNode fetchedOrder = fetched.json();
        assertThat(fetchedOrder.get("orderId").asText()).isEqualTo(orderId);
        assertThat(fetchedOrder.get("totalAmount").decimalValue()).isEqualByComparingTo(new BigDecimal("3.80"));
        assertThat(fetchedOrder.get("createdAt").asText()).isEqualTo(order.get("createdAt").asText());

        // by customer
        Response byCustomer = get("/orders/customer/" + customerId);
        assertThat(byCustomer.status()).isEqualTo(200);
        assertThat(byCustomer.json()).hasSize(1);
        assertThat(byCustomer.json().get(0).get("orderId").asText()).isEqualTo(orderId);

        // delete
        Response deleted = delete("/orders/" + orderId);
        assertThat(deleted.status()).isEqualTo(204);
        assertThat(deleted.body()).isEmpty();

        // fetch again -> 404 with the ErrorResponse from the spec (P9)
        Response gone = get("/orders/" + orderId);
        assertThat(gone.status()).isEqualTo(404);
        JsonNode error = gone.json();
        assertThat(error.get("code").asText()).isEqualTo("ORDER_NOT_FOUND");
        assertThat(error.get("message").asText()).isEqualTo("Order not found: " + orderId);
        assertThat(error.has("timestamp")).isTrue();
    }

    // S3 - concurrency

    /** Fires all bodies at POST /partner-orders at (as close as possible to) the same moment. */
    private static List<Response> postConcurrently(List<String> bodies) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(bodies.size());
        CountDownLatch ready = new CountDownLatch(bodies.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Response>> futures = new ArrayList<>();
            for (String body : bodies) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return post("/partner-orders", body);
                }));
            }
            ready.await();
            start.countDown();

            List<Response> responses = new ArrayList<>();
            for (Future<Response> future : futures) {
                responses.add(future.get());
            }
            return responses;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @Order(2)
    void s3a_concurrentDifferentOrdersAreAllStoredAndFileStaysValid() throws Exception {
        int threads = 20;
        String customerId = uuid();

        List<String> bodies = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            bodies.add(orderJson(uuid(), customerId, ONE_ITEM));
        }

        List<Response> responses = postConcurrently(bodies);

        assertThat(responses).extracting(Response::status).containsOnly(201);
        Set<String> orderIds = new HashSet<>();
        for (Response response : responses) {
            orderIds.add(response.json().get("orderId").asText());
        }
        assertThat(orderIds).as("distinct orderIds").hasSize(threads);

        // no order silently dropped (in memory)
        assertThat(ordersForCustomer(customerId)).isEqualTo(threads);

        // ... and on disk: the file is still one valid JSON array containing all of them
        JsonNode store = readStoreFileFromContainer();
        if (store != null) {
            assertThat(store.isArray()).as("store file is a JSON array").isTrue();
            int onDisk = 0;
            for (JsonNode node : store) {
                if (customerId.equals(node.get("customerId").asText())) {
                    onDisk++;
                }
            }
            assertThat(onDisk).as("orders for this customer in the store file").isEqualTo(threads);
        }
    }

    @Test
    @Order(3)
    void s3b_concurrentDuplicateImportsStoreExactlyOneOrder() throws Exception {
        int rounds = 10;
        int threadsPerRound = 10;
        List<String> failedRounds = new ArrayList<>();

        for (int round = 1; round <= rounds; round++) {
            String partnerOrderId = uuid();
            String customerId = uuid();
            String body = orderJson(partnerOrderId, customerId, ONE_ITEM);

            List<String> bodies = new ArrayList<>();
            for (int i = 0; i < threadsPerRound; i++) {
                bodies.add(body);
            }

            List<Response> responses = postConcurrently(bodies);
            long created = responses.stream().filter(r -> r.status() == 201).count();
            long conflicts = responses.stream().filter(r -> r.status() == 409).count();
            int stored = ordersForCustomer(customerId);

            System.out.printf("[S3b] round %d: 201=%d, 409=%d, stored=%d%n", round, created, conflicts, stored);
            if (created != 1 || conflicts != threadsPerRound - 1 || stored != 1) {
                failedRounds.add("round %d: 201=%d, 409=%d, stored=%d".formatted(round, created, conflicts, stored));
            }
        }

        assertThat(failedRounds)
                .as("rounds where %d identical concurrent imports did not result in exactly one stored order",
                        threadsPerRound)
                .isEmpty();
    }

    // S2 - performance: p95 <= 300 ms with 3,000 orders in the store

    private static final int STORE_SIZE = 3_000;
    private static final int WARM_UP = 20;
    private static final int SAMPLES = 100;
    private static final long P95_LIMIT_MS = 300;

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }

    /** Nearest-rank percentile. */
    private static double percentile(List<Long> nanos, double p) {
        List<Long> sorted = new ArrayList<>(nanos);
        sorted.sort(Long::compare);
        int rank = (int) Math.ceil(p / 100.0 * sorted.size());
        return millis(sorted.get(Math.max(0, rank - 1)));
    }

    private static void expectStatus(Response response, int expected, String what) {
        assertThat(response.status()).as("%s: %s", what, response.body()).isEqualTo(expected);
    }

    @Test
    @Order(4)
    void s2_p95ResponseTimeWithin300msAt3000Orders() throws Exception {
        // 1. Seed the store up to STORE_SIZE orders
        int current = get("/orders").json().size();
        String seedCustomer = uuid();
        long seedStart = System.nanoTime();
        for (int i = current; i < STORE_SIZE; i++) {
            expectStatus(post("/partner-orders", orderJson(uuid(), seedCustomer, ONE_ITEM)), 201, "seed");
        }
        System.out.printf("[S2] seeded %d orders in %.1f s (store now %d)%n",
                Math.max(0, STORE_SIZE - current), (System.nanoTime() - seedStart) / 1e9,
                get("/orders").json().size());

        String perfCustomer = uuid();

        // 2. Warm-up (not measured): JIT, connection pool, caches
        for (int i = 0; i < WARM_UP; i++) {
            String id = post("/partner-orders", orderJson(uuid(), perfCustomer, ONE_ITEM)).json().get("orderId").asText();
            get("/orders");
            get("/orders/" + id);
            delete("/orders/" + id);
        }

        // 3. Measure. POSTs add SAMPLES orders (~3% of the store); the DELETEs remove them again.
        List<Long> postTimes = new ArrayList<>();
        List<Long> listTimes = new ArrayList<>();
        List<Long> fetchTimes = new ArrayList<>();
        List<Long> deleteTimes = new ArrayList<>();
        List<String> createdIds = new ArrayList<>();

        for (int i = 0; i < SAMPLES; i++) {
            Response r = post("/partner-orders", orderJson(uuid(), perfCustomer, ONE_ITEM));
            expectStatus(r, 201, "import");
            postTimes.add(r.nanos());
            createdIds.add(r.json().get("orderId").asText());
        }
        for (int i = 0; i < SAMPLES; i++) {
            Response r = get("/orders");
            expectStatus(r, 200, "list");
            listTimes.add(r.nanos());
        }
        for (String id : createdIds) {
            Response r = get("/orders/" + id);
            expectStatus(r, 200, "fetch");
            fetchTimes.add(r.nanos());
        }
        for (String id : createdIds) {
            Response r = delete("/orders/" + id);
            expectStatus(r, 204, "delete");
            deleteTimes.add(r.nanos());
        }

        // 4. Report (console + CSV evidence for the portfolio) and assert
        record Result(String operation, List<Long> times) {}
        List<Result> results = List.of(
                new Result("POST /partner-orders", postTimes),
                new Result("GET /orders", listTimes),
                new Result("GET /orders/{id}", fetchTimes),
                new Result("DELETE /orders/{id}", deleteTimes));

        StringBuilder csv = new StringBuilder("operation,samples,median_ms,p95_ms,max_ms,store_size\n");
        List<Executable> checks = new ArrayList<>();
        for (Result result : results) {
            double median = percentile(result.times(), 50);
            double p95 = percentile(result.times(), 95);
            double max = percentile(result.times(), 100);
            System.out.printf("[S2] %-22s n=%d median=%.1f ms p95=%.1f ms max=%.1f ms%n",
                    result.operation(), result.times().size(), median, p95, max);
            csv.append("%s,%d,%.2f,%.2f,%.2f,%d%n".formatted(
                    result.operation(), result.times().size(), median, p95, max, STORE_SIZE));
            checks.add(() -> assertThat(p95)
                    .as("p95 of %s (ms)", result.operation())
                    .isLessThanOrEqualTo(P95_LIMIT_MS));
        }

        Path report = Path.of("target", "system-test", "performance.csv");
        Files.createDirectories(report.getParent());
        Files.writeString(report, csv.toString());
        System.out.println("[S2] results written to " + report.toAbsolutePath());

        assertAll(checks);
    }
}
