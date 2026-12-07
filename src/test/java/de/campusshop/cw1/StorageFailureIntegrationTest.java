package de.campusshop.cw1;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/*
 * I32
 *
 * Runs the full application (real controller, service and FileOrderRepository)
 * and makes the storage location unwritable AFTER startup, then checks that an
 * import returns 500 with a STORAGE_ERROR and that nothing is stored.
 *
 * How the write is made to fail: the store's directory is replaced by an
 * ordinary file with the same name, so Files.createDirectories(...) in
 * writeAll throws. Unlike read-only permissions, this also works when the
 * tests run as root (e.g. inside Docker or CI).
 *
 * The directory is broken after startup because load() (@PostConstruct)
 * creates the store, so an unwritable path at startup would stop the
 * application from starting at all rather than producing a 500.
 */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class StorageFailureIntegrationTest {

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry registry) {
        registry.add("app.storage.file", () -> tempDir.resolve("store").resolve("orders.json").toString());
    }

    @Autowired
    private MockMvc mockMvc;

    private static final String CUSTOMER_ID = "550e8400-e29b-41d4-a716-446655440002";

    private static final String VALID_REQUEST = """
            {
                "partnerOrderId": "550e8400-e29b-41d4-a716-446655440001",
                "buyer": {
                    "id": "550e8400-e29b-41d4-a716-446655440002",
                    "fullName": "Alex Smith",
                    "email": "alex.smith@example.com"
                },
                "items": [
                    { "sku": "SKU-001", "name": "Test product", "quantity": 2, "unitPrice": 10.50 }
                ]
            }
            """;

    // I32
    @Test
    void importReturns500AndStoresNothingWhenStoreCannotBeWritten() throws Exception {
        Path storeDir = tempDir.resolve("store");
        Path storeFile = storeDir.resolve("orders.json");

        // the application started normally and created the store
        assertThat(storeFile).exists();

        // break the storage location: replace the directory with a plain file
        Files.delete(storeFile);
        Files.delete(storeDir);
        Files.writeString(storeDir, "not a directory");

        mockMvc.perform(post("/partner-orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_REQUEST))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("STORAGE_ERROR"));

        // memory is only updated after a successful write, so nothing was stored
        mockMvc.perform(get("/orders/customer/{customerId}", CUSTOMER_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }
}
