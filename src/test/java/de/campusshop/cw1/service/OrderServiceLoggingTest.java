package de.campusshop.cw1.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.campusshop.cw1.dto.OrderResponse;
import de.campusshop.cw1.dto.PartnerBuyer;
import de.campusshop.cw1.dto.PartnerItem;
import de.campusshop.cw1.dto.PartnerOrderRequest;
import de.campusshop.cw1.exception.DuplicateOrderException;
import de.campusshop.cw1.mapper.OrderMapper;
import de.campusshop.cw1.repository.OrderRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/*
 * L1 and L2 - generated with AI assistance (time constraints) and reviewed.
 * Captures OrderService's log events with a Logback ListAppender so that
 * both the level and the message can be asserted.
 */
@ExtendWith(MockitoExtension.class)
class OrderServiceLoggingTest {

    private static final String PARTNER_ORDER_ID = "550e8400-e29b-41d4-a716-446655440001";

    @Mock
    private OrderRepository repository;

    private OrderService service;

    private final Logger serviceLogger = (Logger) LoggerFactory.getLogger(OrderService.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-05-01T12:00:00Z"), ZoneOffset.UTC);
        service = new OrderService(repository, new OrderMapper(), clock);

        appender.start();
        serviceLogger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        serviceLogger.detachAppender(appender);
        appender.stop();
    }

    private List<ILoggingEvent> eventsAt(Level level) {
        return appender.list.stream()
                .filter(event -> event.getLevel() == level)
                .toList();
    }

    private static PartnerOrderRequest request() {
        return new PartnerOrderRequest(
                PARTNER_ORDER_ID,
                new PartnerBuyer(
                        "550e8400-e29b-41d4-a716-446655440002",
                        "Alex Smith",
                        "alex.smith@example.com"
                ),
                List.of(new PartnerItem("SKU-001", "Keyboard", 2, new BigDecimal("25.00"))),
                "source-1"
        );
    }

    // L1
    @Test
    void successfulImportLogsInfoEventWithOrderId() {
        when(repository.existsByExternalOrderId(PARTNER_ORDER_ID)).thenReturn(false);

        OrderResponse response = service.importOrder(request());

        List<ILoggingEvent> infoEvents = eventsAt(Level.INFO);
        assertThat(infoEvents).hasSize(1);
        assertThat(infoEvents.get(0).getFormattedMessage())
                .contains(response.orderId())
                .contains(PARTNER_ORDER_ID);
        assertThat(eventsAt(Level.WARN)).isEmpty();
    }

    // L2
    @Test
    void duplicateImportLogsWarningWithPartnerOrderId() {
        when(repository.existsByExternalOrderId(PARTNER_ORDER_ID)).thenReturn(true);

        assertThatThrownBy(() -> service.importOrder(request()))
                .isInstanceOf(DuplicateOrderException.class);

        List<ILoggingEvent> warnEvents = eventsAt(Level.WARN);
        assertThat(warnEvents).hasSize(1);
        assertThat(warnEvents.get(0).getFormattedMessage()).contains(PARTNER_ORDER_ID);
        // no "imported" success event for a rejected duplicate
        assertThat(eventsAt(Level.INFO)).isEmpty();
    }
}
