package de.campusshop.cw1.service;

import de.campusshop.cw1.dto.PartnerBuyer;
import de.campusshop.cw1.dto.OrderResponse;
import de.campusshop.cw1.dto.PartnerItem;
import de.campusshop.cw1.dto.PartnerOrderRequest;
import de.campusshop.cw1.exception.DuplicateOrderException;
import de.campusshop.cw1.exception.OrderNotFoundException;
import de.campusshop.cw1.mapper.OrderMapper;
import de.campusshop.cw1.model.Order;
import de.campusshop.cw1.model.OrderItem;
import de.campusshop.cw1.model.OrderStatus;
import de.campusshop.cw1.repository.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock
    private OrderRepository repository;

    private OrderService service;

    private final Clock clock = Clock.fixed(
            Instant.parse("2026-05-01T12:00:00Z"),
            ZoneOffset.UTC
    );

    @BeforeEach
    void setUp() {
        service = new OrderService(repository, new OrderMapper(), clock);
    }

    // U11
    @Test
    void importOrderPersistsAndReturnsResponse() {
        PartnerOrderRequest request = createRequest();

        when(repository.existsByExternalOrderId(request.partnerOrderId()))
                .thenReturn(false);

        OrderResponse response = service.importOrder(request);

        assertThat(response.orderId()).isNotBlank();
        assertThat(UUID.fromString(response.orderId())).isNotNull();

        assertThat(response.externalOrderId())
                .isEqualTo(request.partnerOrderId());
        assertThat(response.customerId())
                .isEqualTo(request.buyer().id());
        assertThat(response.status()).isEqualTo(OrderStatus.IMPORTED);
        assertThat(response.totalAmount())
                .isEqualByComparingTo(new BigDecimal("73.99"));
        assertThat(response.createdAt()).isEqualTo(clock.instant());

        ArgumentCaptor<Order> captor =
                ArgumentCaptor.forClass(Order.class);

        verify(repository).save(captor.capture());

        Order savedOrder = captor.getValue();

        assertThat(savedOrder.orderId()).isEqualTo(response.orderId());
        assertThat(savedOrder.externalOrderId())
                .isEqualTo(request.partnerOrderId());
        assertThat(savedOrder.customerId())
                .isEqualTo(request.buyer().id());
        assertThat(savedOrder.status()).isEqualTo(OrderStatus.IMPORTED);
        assertThat(savedOrder.totalAmount())
                .isEqualByComparingTo(new BigDecimal("73.99"));
        assertThat(savedOrder.createdAt()).isEqualTo(clock.instant());
        assertThat(savedOrder.items()).hasSize(2);
    }

    // U12
    @Test
    void importOrderRejectsDuplicatePartnerOrderId() {
        PartnerOrderRequest request = createRequest();

        when(repository.existsByExternalOrderId(request.partnerOrderId()))
                .thenReturn(true);

        assertThatThrownBy(() -> service.importOrder(request))
                .isInstanceOf(DuplicateOrderException.class);

        verify(repository, never()).save(any(Order.class));
    }

    // U14
    @Test
    void findByIdThrowsWhenMissing() {
        String orderId = "missing-order-123";

        when(repository.findById(orderId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.findById(orderId))
                .isInstanceOf(OrderNotFoundException.class)
                .hasMessageContaining(orderId);
    }

    // U13
    @Test
    void findByIdReturnsResponseWhenFound() {
        Order order = createOrder();

        when(repository.findById(order.orderId()))
                .thenReturn(Optional.of(order));

        OrderResponse response = service.findById(order.orderId());

        assertThat(response.orderId()).isEqualTo(order.orderId());
        assertThat(response.externalOrderId())
                .isEqualTo(order.externalOrderId());
        assertThat(response.customerId()).isEqualTo(order.customerId());
        assertThat(response.status()).isEqualTo(order.status());
        assertThat(response.totalAmount())
                .isEqualByComparingTo(order.totalAmount());
        assertThat(response.createdAt()).isEqualTo(order.createdAt());
        assertThat(response.items()).hasSize(order.items().size());
    }

    // U16
    @Test
    void findByCustomerIdReturnsEmptyListWhenNoOrdersExist() {
        String customerId = "customer-with-no-orders";

        when(repository.findByCustomerId(customerId))
                .thenReturn(List.of());

        List<OrderResponse> responses =
                service.findByCustomerId(customerId);

        assertThat(responses).isEmpty();
        verify(repository).findByCustomerId(customerId);
    }

    // U18
    @Test
    void deleteByIdThrowsWhenOrderDoesNotExist() {
        String orderId = "missing-order-123";

        when(repository.deleteById(orderId)).thenReturn(false);

        assertThatThrownBy(() -> service.deleteById(orderId))
                .isInstanceOf(OrderNotFoundException.class)
                .hasMessageContaining(orderId);

        verify(repository).deleteById(orderId);
    }

    // U17
    @Test
    void deleteByIdSucceedsWhenOrderExists() {
        String orderId = "existing-order-123";

        when(repository.deleteById(orderId)).thenReturn(true);

        service.deleteById(orderId);

        verify(repository).deleteById(orderId);
    }

    // U15
    @Test
    void findByCustomerIdReturnsThatCustomersOrders() {
        String customerId = "customer-456";
        Order first = createOrder("order-1", "partner-1", customerId);
        Order second = createOrder("order-2", "partner-2", customerId);

        when(repository.findByCustomerId(customerId))
                .thenReturn(List.of(first, second));

        List<OrderResponse> responses = service.findByCustomerId(customerId);

        assertThat(responses).hasSize(2);
        assertThat(responses)
                .extracting(OrderResponse::orderId)
                .containsExactly("order-1", "order-2");
        assertThat(responses)
                .extracting(OrderResponse::customerId)
                .containsOnly(customerId);

        verify(repository).findByCustomerId(customerId);
    }

    // U19
    @Test
    void findAllReturnsAllOrdersAsDtos() {
        Order first = createOrder("order-1", "partner-1", "customer-1");
        Order second = createOrder("order-2", "partner-2", "customer-2");

        when(repository.findAll()).thenReturn(List.of(first, second));

        List<OrderResponse> responses = service.findAll();

        assertThat(responses).hasSize(2);

        OrderResponse firstResponse = responses.get(0);
        assertThat(firstResponse.orderId()).isEqualTo(first.orderId());
        assertThat(firstResponse.externalOrderId()).isEqualTo(first.externalOrderId());
        assertThat(firstResponse.customerId()).isEqualTo(first.customerId());
        assertThat(firstResponse.status()).isEqualTo(first.status());
        assertThat(firstResponse.totalAmount())
                .isEqualByComparingTo(first.totalAmount());
        assertThat(firstResponse.createdAt()).isEqualTo(first.createdAt());
        assertThat(firstResponse.items()).hasSize(first.items().size());

        assertThat(responses.get(1).orderId()).isEqualTo(second.orderId());
        assertThat(responses.get(1).customerId()).isEqualTo(second.customerId());

        verify(repository).findAll();
    }

    // U20
    @Test
    void storageExceptionFromRepositoryIsPassedOn() {
        PartnerOrderRequest request = createRequest();
        RuntimeException storageFailure =
                new IllegalStateException("Storage unavailable");

        when(repository.existsByExternalOrderId(request.partnerOrderId()))
                .thenReturn(false);
        doThrow(storageFailure).when(repository).save(any(Order.class));

        // The service must not swallow or replace the exception
        assertThatThrownBy(() -> service.importOrder(request))
                .isSameAs(storageFailure);
    }

    private Order createOrder(String orderId, String externalOrderId, String customerId) {
        return new Order(
                orderId,
                externalOrderId,
                customerId,
                OrderStatus.IMPORTED,
                new BigDecimal("73.99"),
                clock.instant(),
                List.of(
                        new OrderItem(
                                "SKU-001",
                                "Keyboard",
                                2,
                                new BigDecimal("25.00")
                        ),
                        new OrderItem(
                                "SKU-002",
                                "Mouse",
                                1,
                                new BigDecimal("23.99")
                        )
                )
        );
    }

    private PartnerOrderRequest createRequest() {
        return new PartnerOrderRequest(
                "550e8400-e29b-41d4-a716-446655440001",
                new PartnerBuyer(
                        "550e8400-e29b-41d4-a716-446655440002",
                        "Alex Smith",
                        "alex.smith@example.com"
                ),
                List.of(
                        new PartnerItem(
                                "SKU-001",
                                "Keyboard",
                                2,
                                new BigDecimal("25.00")
                        ),
                        new PartnerItem(
                                "SKU-002",
                                "Mouse",
                                1,
                                new BigDecimal("23.99")
                        )
                ),
                "source-1"
        );
    }

    private Order createOrder() {
        return new Order(
                "internal-order-789",
                "partner-order-123",
                "customer-456",
                OrderStatus.IMPORTED,
                new BigDecimal("73.99"),
                clock.instant(),
                List.of(
                        new OrderItem(
                                "SKU-001",
                                "Keyboard",
                                2,
                                new BigDecimal("25.00")
                        ),
                        new OrderItem(
                                "SKU-002",
                                "Mouse",
                                1,
                                new BigDecimal("23.99")
                        )
                )
        );
    }
}