package de.campusshop.cw1.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.campusshop.cw1.dto.PartnerOrderRequest;
import de.campusshop.cw1.exception.StorageException;
import de.campusshop.cw1.service.OrderService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/*
 * L3 and L4 - Logging of exceptions in GlobalExceptionHandler
 * These log lines are written by GlobalExceptionHandler, which only runs
 * inside Spring MVC, so they are tested through MockMvc.
 */
@WebMvcTest(OrderController.class)
class ExceptionHandlerLoggingTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private OrderService service;

    private final Logger handlerLogger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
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
        handlerLogger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        handlerLogger.detachAppender(appender);
        appender.stop();
    }

    private List<ILoggingEvent> eventsAt(Level level) {
        return appender.list.stream()
                .filter(event -> event.getLevel() == level)
                .toList();
    }

    // L3 (validation failure)
    @Test
    void rejectedImportLogsWarning() throws Exception {
        String invalidRequest = VALID_REQUEST.replace("\"quantity\": 2", "\"quantity\": 0");

        mockMvc.perform(post("/partner-orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidRequest))
                .andExpect(status().isBadRequest());

        List<ILoggingEvent> warnEvents = eventsAt(Level.WARN);
        assertThat(warnEvents).hasSize(1);
        assertThat(warnEvents.get(0).getFormattedMessage()).contains("Request validation failed");
        assertThat(eventsAt(Level.ERROR)).isEmpty();
    }

    // L3 (malformed JSON)
    @Test
    void malformedImportLogsWarning() throws Exception {
        mockMvc.perform(post("/partner-orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"partnerOrderId\": "))
                .andExpect(status().isBadRequest());

        List<ILoggingEvent> warnEvents = eventsAt(Level.WARN);
        assertThat(warnEvents).hasSize(1);
        assertThat(warnEvents.get(0).getFormattedMessage()).contains("Malformed request body");
    }

    // L4
    @Test
    void persistenceFailureLogsErrorWithException() throws Exception {
        when(service.importOrder(any(PartnerOrderRequest.class)))
                .thenThrow(new StorageException(
                        "Could not write orders to /app/data/orders.json",
                        new IOException("No space left on device")));

        mockMvc.perform(post("/partner-orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_REQUEST))
                .andExpect(status().isInternalServerError());

        List<ILoggingEvent> errorEvents = eventsAt(Level.ERROR);
        assertThat(errorEvents).hasSize(1);

        ILoggingEvent event = errorEvents.get(0);
        // the exception itself is attached to the log event (stack trace + context)
        assertThat(event.getThrowableProxy()).isNotNull();
        assertThat(event.getThrowableProxy().getClassName())
                .isEqualTo(StorageException.class.getName());
        assertThat(event.getThrowableProxy().getMessage())
                .contains("/app/data/orders.json");
    }
}
