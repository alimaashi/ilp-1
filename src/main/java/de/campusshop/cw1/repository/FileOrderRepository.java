package de.campusshop.cw1.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.campusshop.cw1.config.StorageProperties;
import de.campusshop.cw1.exception.StorageException;
import de.campusshop.cw1.model.Order;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.actuate.endpoint.web.Link;
import org.springframework.stereotype.Repository;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import java.util.Objects;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

/**
 * JSON-file backed {@link OrderRepository}.
 *
 * <p>TODO (student): implement file persistence with Jackson {@code ObjectMapper} and
 * {@code Path}/{@code Files} (Week 5; CW1 spec §5). Store <b>all orders in ONE file as a single
 * JSON array</b> — not one file per order. Suggested approach: hold the orders in the in-memory
 * {@code ordersById} map for fast lookup and rewrite the whole array after each mutation, under the
 * {@code lock}. Create the parent directory and an empty {@code []} file if missing; write
 * atomically (temp file + {@code Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)}) so a crash never
 * leaves a half-written store (Appendix D.2). Date serialisation is handled by the {@code ObjectMapper}
 * configuration (Appendix D.3).
 */
@Repository
public class FileOrderRepository implements OrderRepository {

    private static final Logger log = LoggerFactory.getLogger(FileOrderRepository.class);

    private final ObjectMapper objectMapper;
    private final Path storagePath;
    private final Map<String, Order> ordersById = new LinkedHashMap<>();
    private final Object lock = new Object();

    public FileOrderRepository(ObjectMapper objectMapper, StorageProperties properties) {
        this.objectMapper = objectMapper;
        this.storagePath = Path.of(properties.file());
    }

    /** Initialise the store: create parent dir + empty file if needed, then load existing orders. */
    @PostConstruct
    public void load() {
        synchronized (lock) {
            try {
                boolean fileExists = Files.exists(storagePath);
                List<Order> orders = readAll();

                if (!fileExists) {
                    writeAll(orders);
                    log.info("Created empty order store at {}", storagePath);
                }

                ordersById.clear();

                for (Order order : orders) {
                    ordersById.put(order.orderId(), order);
                }

                log.info("Loaded {} orders from {}",
                        orders.size(), storagePath);

            } catch (StorageException e) {
                log.error("Failed to load order store from {}",
                        storagePath, e);
                throw e;
            }
        }
    }


    @Override
    public Order save(Order order) {
        String orderId = order.orderId();

        synchronized (lock) {
            Map<String, Order> updatedOrders =
                    new LinkedHashMap<>(ordersById);
            updatedOrders.put(orderId, order);
            writeAll(new ArrayList<>(updatedOrders.values()));
            // Update memory only after persistence succeeds
            ordersById.clear();
            ordersById.putAll(updatedOrders);
            log.info("Successfully saved order {}", orderId);
            return order;
        }
    }

    /** Read the whole file into a list. A missing or empty file means an empty store ([]). */
    private List<Order> readAll() {
        if (!Files.exists(storagePath)) {
            log.debug("Order store does not exist at {}", storagePath);
            return new ArrayList<>();
        }

        try {
            String content = Files.readString(storagePath);

            if (content.isBlank()) {
                log.debug("Order store is empty at {}", storagePath);
                return new ArrayList<>();
            }

            List<Order> orders = objectMapper.readValue(
                    content,
                    new TypeReference<List<Order>>() {}
            );

            return orders == null ? new ArrayList<>() : orders;

        } catch (IOException e) {
            throw new StorageException(
                    "Could not read orders from " + storagePath, e
            );
        }
    }


    /**
     * Serialise the whole list and replace the file atomically.
     */
    private void writeAll(List<Order> orders) {
        Path target = storagePath.toAbsolutePath();
        Path parent = target.getParent();
        Path tmp = null;

        try {
            Files.createDirectories(parent);
            tmp = Files.createTempFile(parent, "orders-", ".json");

            objectMapper.writeValue(tmp.toFile(), orders);
            Files.move(
                    tmp,
                    target,
                    REPLACE_EXISTING,
                    ATOMIC_MOVE
            );
            log.info("Successfully wrote {} orders to {}",
                    orders.size(), storagePath);

        } catch (IOException e) {
            log.error("Failed to save orders");
            throw new StorageException(
                    "Could not write orders to " + storagePath, e
            );
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException e) {
                    log.warn("Could not delete temporary file {}", tmp, e);
                }
            }
        }
    }

    @Override
    public Optional<Order> findById(String orderId) {
        synchronized (lock) {
            Optional<Order> result =
                    Optional.ofNullable(ordersById.get(orderId));

            log.debug("Lookup for order {}: {}",
                    orderId, result.isPresent() ? "found" : "not found");

            return result;
        }
    }

    @Override
    public List<Order> findAll() {
        synchronized (lock) {
            List<Order> result =
                    new ArrayList<>(ordersById.values());

            log.debug("Retrieved {} orders", result.size());
            return result;
        }
    }

    @Override
    public List<Order> findByCustomerId(String customerId) {
        synchronized (lock) {
            List<Order> result = ordersById.values()
                    .stream().filter(order -> Objects.equals(order.customerId(), customerId)).toList();
            log.debug("Lookup for order with customer ID {}: {}",
                    customerId, result.isEmpty() ? "not found" : "found");
            return result;
        }
    }


    @Override
    public boolean deleteById(String orderId) {
        synchronized (lock) {
            if (!ordersById.containsKey(orderId)) {
                log.debug("Order {} not found for deletion", orderId);
                return false;
            }

            Map<String, Order> updatedOrders =
                    new LinkedHashMap<>(ordersById);

            updatedOrders.remove(orderId);

            writeAll(new ArrayList<>(updatedOrders.values()));

            ordersById.clear();
            ordersById.putAll(updatedOrders);

            log.info("Successfully deleted order {}", orderId);
            return true;
        }
    }

    @Override
    public boolean existsByExternalOrderId(String externalOrderId) {
        synchronized (lock) {
            boolean result = ordersById.values().stream()
                    .anyMatch(order ->
                            Objects.equals(
                                    order.externalOrderId(),
                                    externalOrderId
                            ));
            log.info("Lookup for external order ID: {}", result ? "found" : "not found");
            return result;
        }
    }
}
