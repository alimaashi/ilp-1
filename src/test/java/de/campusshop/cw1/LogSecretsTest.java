package de.campusshop.cw1;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/*
 * L5
 * Starts the full application with a fake secret in its configuration,
 * sends a mix of successful and failing requests, and checks that the
 * secret never appears in any log message or logged exception.
 *
 */
@SpringBootTest(properties = {
        "app.partner-api-key=TEST-SECRET-9f3a7c",
        "logging.level.de.campusshop.cw1=DEBUG"
})
@AutoConfigureMockMvc
class LogSecretsTest {

    private static final String SECRET = "TEST-SECRET-9f3a7c";

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry registry) {
        registry.add("app.storage.file", () -> tempDir.resolve("orders.json").toString());
    }

    @Autowired
    private MockMvc mockMvc;

    private final Logger rootLogger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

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

    @BeforeEach
    void attachAppender() {
        appender.start();
        rootLogger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        rootLogger.detachAppender(appender);
        appender.stop();
    }

    /** Every logged message plus the messages of any attached exceptions (and their causes). */
    private List<String> allLoggedText() {
        List<String> text = new ArrayList<>();
        for (ILoggingEvent event : appender.list) {
            text.add(event.getFormattedMessage());
            for (IThrowableProxy t = event.getThrowableProxy(); t != null; t = t.getCause()) {
                text.add(t.getClassName() + ": " + t.getMessage());
            }
        }
        return text;
    }

    // L5
    @Test
    void fakeSecretNeverAppearsInLogs() throws Exception {
        // successful import
        mockMvc.perform(MockMvcRequestBuilders.post("/partner-orders")
                .contentType(MediaType.APPLICATION_JSON).content(VALID_REQUEST));
        // duplicate import (409)
        mockMvc.perform(MockMvcRequestBuilders.post("/partner-orders")
                .contentType(MediaType.APPLICATION_JSON).content(VALID_REQUEST));
        // validation failure (400)
        mockMvc.perform(MockMvcRequestBuilders.post("/partner-orders")
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_REQUEST.replace("\"quantity\": 2", "\"quantity\": 0")));
        // malformed JSON (400)
        mockMvc.perform(MockMvcRequestBuilders.post("/partner-orders")
                .contentType(MediaType.APPLICATION_JSON).content("{ \"partnerOrderId\": "));
        // reads, not found (404) and delete
        mockMvc.perform(MockMvcRequestBuilders.get("/orders"));
        mockMvc.perform(MockMvcRequestBuilders.get("/orders/00000000-0000-4000-8000-000000000000"));
        mockMvc.perform(MockMvcRequestBuilders.delete("/orders/00000000-0000-4000-8000-000000000000"));

        List<String> logged = allLoggedText();

        // sanity check: the requests really produced log output
        Assertions.assertThat(logged).isNotEmpty();
        Assertions.assertThat(logged).noneMatch(line -> line != null && line.contains(SECRET));
    }
}
