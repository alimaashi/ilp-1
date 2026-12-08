package de.campusshop.cw1.repository;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import de.campusshop.cw1.config.StorageProperties;
import de.campusshop.cw1.exception.StorageException;
import de.campusshop.cw1.model.Order;
import de.campusshop.cw1.model.OrderItem;
import de.campusshop.cw1.model.OrderStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

class FileOrderRepositoryTest {

    @TempDir
    Path tempDir;

    private FileOrderRepository createRepository(Path file) {
        ObjectMapper objectMapper = new ObjectMapper();
        StorageProperties properties =
                new StorageProperties(file.toString());

        return new FileOrderRepository(objectMapper, properties);
    }

    // I17
    @Test
    void load_createsMissingFileAndLoadsEmptyStore() throws Exception {
        Path file = tempDir.resolve("orders.json");
        FileOrderRepository repository = createRepository(file);

        assertFalse(Files.exists(file));

        repository.load();

        assertTrue(Files.exists(file));
        assertEquals("[]", Files.readString(file));
        assertTrue(repository.findAll().isEmpty());
    }

    // I18
    @Test
    void load_treatsEmptyFileAsEmptyStore() throws Exception {
        Path file = tempDir.resolve("orders.json");
        Files.createFile(file);

        FileOrderRepository repository = createRepository(file);

        assertDoesNotThrow(repository::load);
        assertTrue(repository.findAll().isEmpty());
    }

    // I18b
    @Test
    void load_treatsWhitespaceOnlyFileAsEmptyStore() throws Exception {
        Path file = tempDir.resolve("orders.json");
        Files.writeString(file, "   \n\t  ");

        FileOrderRepository repository = createRepository(file);

        assertDoesNotThrow(repository::load);
        assertTrue(repository.findAll().isEmpty());
    }

    // I18c
    @Test
    void load_treatsEmptyJsonArrayAsEmptyStore() throws Exception {
        Path file = tempDir.resolve("orders.json");
        Files.writeString(file, "[]");

        FileOrderRepository repository = createRepository(file);

        repository.load();

        assertTrue(repository.findAll().isEmpty());
    }

    // I18d
    @Test
    void load_treatsJsonNullAsEmptyStore() throws Exception {
        Path file = tempDir.resolve("orders.json");
        Files.writeString(file, "null");

        FileOrderRepository repository = createRepository(file);

        assertDoesNotThrow(repository::load);
        assertTrue(repository.findAll().isEmpty());
    }

    // I36
    @Test
    void load_readsOrdersFromJsonArray() throws Exception {
        Path file = tempDir.resolve("orders.json");
        String json = """
                [
                    {
                        "orderId": "order-123"
                    }
                ]
                """;

        Files.writeString(file, json);

        FileOrderRepository repository = createRepository(file);

        repository.load();

        assertEquals(1, repository.findAll().size());
        assertTrue(repository.findById("order-123").isPresent());
    }

    // I33
    @Test
    void load_throwsStorageExceptionForInvalidJson() throws Exception {
        Path file = tempDir.resolve("orders.json");
        Files.writeString(file, "{ this is not valid JSON }");

        FileOrderRepository repository = createRepository(file);

        assertThrows(
                StorageException.class,
                repository::load
        );
    }

    private static ObjectMapper productionLikeMapper() {
        return new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    /** A repository on the given file, loaded and ready to use as after @PostConstruct. */
    private FileOrderRepository openRepository(Path file) {
        FileOrderRepository repository = new FileOrderRepository(
                productionLikeMapper(),
                new StorageProperties(file.toString())
        );
        repository.load();
        return repository;
    }

    private Path storeFile() {
        return tempDir.resolve("orders.json");
    }

    private static Order order(String orderId, String externalOrderId, String customerId) {
        return new Order(
                orderId,
                externalOrderId,
                customerId,
                OrderStatus.IMPORTED,
                new BigDecimal("73.99"),
                Instant.parse("2026-05-01T12:00:00Z"),
                List.of(
                        new OrderItem("BOOK-1", "Clean Code", 2, new BigDecimal("32.50")),
                        new OrderItem("USB-CABLE", "USB-C Cable", 1, new BigDecimal("8.99"))
                )
        );
    }

    private static final Order ORDER_A = order("order-a", "external-a", "customer-1");
    private static final Order ORDER_B = order("order-b", "external-b", "customer-1");
    private static final Order ORDER_C = order("order-c", "external-c", "customer-2");

    /** Compares orders field by field, treating 32.50 and 32.5 as equal. */
    private static void assertSameOrder(Order actual, Order expected) {
        assertThat(actual)
                .usingRecursiveComparison()
                .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .isEqualTo(expected);
    }

    // I16
    @Test
    void savedOrdersSurviveRestart() {
        FileOrderRepository first = openRepository(storeFile());
        first.save(ORDER_A);
        first.save(ORDER_B);

        FileOrderRepository restarted = openRepository(storeFile());

        List<Order> orders = restarted.findAll();
        assertThat(orders).hasSize(2);
        assertSameOrder(orders.get(0), ORDER_A);
        assertSameOrder(orders.get(1), ORDER_B);
    }

    // I19
    @Test
    void findByIdReturnsOrderWhenPresent() {
        FileOrderRepository repository = openRepository(storeFile());
        repository.save(ORDER_A);

        assertThat(repository.findById("order-a"))
                .hasValueSatisfying(found -> assertSameOrder(found, ORDER_A));
    }

    // I20
    @Test
    void findByIdReturnsEmptyWhenMissing() {
        FileOrderRepository repository = openRepository(storeFile());
        repository.save(ORDER_A);

        assertThat(repository.findById("does-not-exist")).isEmpty();
    }

    // I21
    @Test
    void findAllReturnsAllSavedOrders() {
        FileOrderRepository repository = openRepository(storeFile());
        repository.save(ORDER_A);
        repository.save(ORDER_B);
        repository.save(ORDER_C);

        assertThat(repository.findAll())
                .extracting(Order::orderId)
                .containsExactly("order-a", "order-b", "order-c");
    }

    // I22
    @Test
    void savingExistingOrderIdReplacesStoredOrder() {
        FileOrderRepository repository = openRepository(storeFile());
        repository.save(ORDER_A);

        Order replacement = new Order(
                "order-a",
                "external-a",
                "customer-1",
                OrderStatus.FAILED,
                new BigDecimal("10.00"),
                Instant.parse("2026-05-02T09:00:00Z"),
                List.of(new OrderItem("PEN-1", "Pen", 10, new BigDecimal("1.00")))
        );
        repository.save(replacement);

        assertThat(repository.findAll()).hasSize(1);
        assertSameOrder(repository.findById("order-a").orElseThrow(), replacement);

        // the replacement is also what was written to disk
        FileOrderRepository restarted = openRepository(storeFile());
        assertThat(restarted.findAll()).hasSize(1);
        assertSameOrder(restarted.findById("order-a").orElseThrow(), replacement);
    }

    // I23
    @Test
    void findByCustomerIdReturnsOnlyThatCustomersOrders() {
        FileOrderRepository repository = openRepository(storeFile());
        repository.save(ORDER_A);
        repository.save(ORDER_B);
        repository.save(ORDER_C);

        assertThat(repository.findByCustomerId("customer-1"))
                .extracting(Order::orderId)
                .containsExactlyInAnyOrder("order-a", "order-b");
    }

    // I24
    @Test
    void findByCustomerIdReturnsEmptyListForUnknownCustomer() {
        FileOrderRepository repository = openRepository(storeFile());
        repository.save(ORDER_A);

        assertThat(repository.findByCustomerId("unknown-customer")).isEmpty();
    }

    // I25
    @Test
    void deleteByIdRemovesExistingOrderAndReturnsTrue() {
        FileOrderRepository repository = openRepository(storeFile());
        repository.save(ORDER_A);
        repository.save(ORDER_B);

        assertTrue(repository.deleteById("order-a"));

        assertThat(repository.findById("order-a")).isEmpty();
        assertThat(repository.findAll()).extracting(Order::orderId).containsExactly("order-b");

        // the deletion is persisted, not just held in memory
        FileOrderRepository restarted = openRepository(storeFile());
        assertThat(restarted.findAll()).extracting(Order::orderId).containsExactly("order-b");
    }

    // I26
    @Test
    void deleteByIdReturnsFalseForMissingOrderAndLeavesStoreUnchanged() throws Exception {
        FileOrderRepository repository = openRepository(storeFile());
        repository.save(ORDER_A);
        String before = Files.readString(storeFile());

        assertFalse(repository.deleteById("does-not-exist"));

        assertThat(repository.findAll()).hasSize(1);
        assertEquals(before, Files.readString(storeFile()));
    }

    // I27
    @Test
    void existsByExternalOrderIdReturnsTrueWhenPresent() {
        FileOrderRepository repository = openRepository(storeFile());
        repository.save(ORDER_A);

        assertTrue(repository.existsByExternalOrderId("external-a"));
    }

    // I28
    @Test
    void existsByExternalOrderIdReturnsFalseWhenAbsent() {
        FileOrderRepository repository = openRepository(storeFile());
        repository.save(ORDER_A);

        // an internal orderId must not count as an external one
        assertFalse(repository.existsByExternalOrderId("order-a"));
        assertFalse(repository.existsByExternalOrderId("external-unknown"));
    }

    // I34 (boundary 0 -> 1); also checks the on-disk format (R9)
    @Test
    void firstSaveIntoEmptyStoreWritesOneElementJsonArray() throws Exception {
        FileOrderRepository repository = openRepository(storeFile());
        assertEquals("[]", Files.readString(storeFile()).trim());

        repository.save(ORDER_A);

        JsonNode stored = new ObjectMapper().readTree(Files.readString(storeFile()));
        assertTrue(stored.isArray(), "store must be a single JSON array");
        assertEquals(1, stored.size());
        assertEquals("order-a", stored.get(0).get("orderId").asText());
        // createdAt is written as an ISO-8601 string, not a numeric timestamp
        assertTrue(stored.get(0).get("createdAt").isTextual());
        assertEquals("2026-05-01T12:00:00Z", stored.get(0).get("createdAt").asText());
    }

    // I35 (boundary 1 -> 0)
    @Test
    void deletingLastOrderLeavesStoreThatReadsBackAsEmpty() throws Exception {
        FileOrderRepository repository = openRepository(storeFile());
        repository.save(ORDER_A);

        assertTrue(repository.deleteById("order-a"));

        JsonNode stored = new ObjectMapper().readTree(Files.readString(storeFile()));
        assertTrue(stored.isArray());
        assertEquals(0, stored.size());

        FileOrderRepository restarted = openRepository(storeFile());
        assertThat(restarted.findAll()).isEmpty();
    }
}