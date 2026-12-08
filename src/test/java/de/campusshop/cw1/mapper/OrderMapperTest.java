package de.campusshop.cw1.mapper;

import de.campusshop.cw1.dto.*;
import de.campusshop.cw1.dto.PartnerBuyer;
import de.campusshop.cw1.model.Order;
import de.campusshop.cw1.model.OrderItem;
import de.campusshop.cw1.model.OrderStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OrderMapperTest {

    private static final String ORDER_ID = "internal-order-789";
    private static final Instant CREATED_AT = Instant.parse("2026-10-28T10:00:00Z");

    private final OrderMapper mapper = new OrderMapper();

    // helpers
    private static PartnerBuyer buyer() {
        return new PartnerBuyer("customer-456", "Alex Smith", "alex.smith@example.com");
    }

    private static PartnerOrderRequest requestWith(PartnerItem... items) {
        return new PartnerOrderRequest("partner-order-123", buyer(), List.of(items), "source-1");
    }

    private static PartnerItem item(String sku, String name, int qty, String unitPrice) {
        return new PartnerItem(sku, name, qty, new BigDecimal(unitPrice));
    }

    private Order map(PartnerOrderRequest request) {
        return mapper.toDomain(request, ORDER_ID, CREATED_AT);
    }


// toDomain: IDs, metadata and item mapping

    // U5, U6, U9
    @Test
    void toDomainComputesTotalAndCopiesIds() {
        PartnerOrderRequest request = requestWith(
                item("SKU-001", "Keyboard", 2, "25.00"),
                item("SKU-002", "Mouse", 1, "15.50")
        );

        Order result = map(request);

        // Assert the IDs and metadata
        assertThat(result.orderId()).isEqualTo(ORDER_ID);
        assertThat(result.externalOrderId()).isEqualTo("partner-order-123");
        assertThat(result.customerId()).isEqualTo("customer-456");
        assertThat(result.status()).isEqualTo(OrderStatus.IMPORTED);
        assertThat(result.createdAt()).isEqualTo(CREATED_AT);

        // Assert that total = (2 * 25.00) + (1 * 15.50) = 65.50
        assertThat(result.totalAmount()).isEqualByComparingTo("65.50");

        // Assert that items are mapped correctly, in order
        assertThat(result.items()).containsExactly(
                new OrderItem("SKU-001", "Keyboard", 2, new BigDecimal("25.00")),
                new OrderItem("SKU-002", "Mouse", 1, new BigDecimal("15.50"))
        );
    }

    // U21
    @Test
    void toDomainUsesSuppliedOrderIdAndTimestampNotRequestValues() {
        PartnerOrderRequest request = requestWith(item("SKU-001", "Keyboard", 1, "10.00"));
        Instant otherTime = Instant.parse("2027-01-01T00:00:00Z");

        Order result = mapper.toDomain(request, "another-internal-id", otherTime);

        // The internal ID must come from the argument, never from the partner's ID
        assertThat(result.orderId()).isEqualTo("another-internal-id");
        assertThat(result.orderId()).isNotEqualTo(result.externalOrderId());
        assertThat(result.createdAt()).isEqualTo(otherTime);
    }

    // U22
    @Test
    void toDomainAlwaysSetsStatusToImported() {
        Order result = map(requestWith(item("SKU-001", "Keyboard", 1, "10.00")));

        assertThat(result.status()).isEqualTo(OrderStatus.IMPORTED);
    }

    // U23
    @Test
    void toDomainPreservesItemOrder() {
        PartnerOrderRequest request = requestWith(
                item("SKU-C", "Cable", 1, "3.00"),
                item("SKU-A", "Adapter", 1, "1.00"),
                item("SKU-B", "Battery", 1, "2.00")
        );

        Order result = map(request);

        assertThat(result.items())
                .extracting(OrderItem::sku)
                .containsExactly("SKU-C", "SKU-A", "SKU-B");
    }

    // U24
    @Test
    void toDomainKeepsDuplicateSkusAsSeparateLines() {
        PartnerOrderRequest request = requestWith(
                item("SKU-001", "Keyboard", 1, "25.00"),
                item("SKU-001", "Keyboard", 2, "25.00")
        );

        Order result = map(request);

        // Mapper should not merge lines; total covers both
        assertThat(result.items()).hasSize(2);
        assertThat(result.totalAmount()).isEqualByComparingTo("75.00");
    }


    // toDomain: total calculation

    // U4, U6
    @Test
    void toDomainComputesTotalForSingleItem() {
        Order result = map(requestWith(item("SKU-003", "Monitor", 3, "19.99")));

        // Assert that total = 3 * 19.99 = 59.97
        assertThat(result.totalAmount()).isEqualByComparingTo("59.97");
        assertThat(result.items()).containsExactly(
                new OrderItem("SKU-003", "Monitor", 3, new BigDecimal("19.99"))
        );
    }

    // U4
    @Test
    void toDomainComputesTotalForSingleItemWithQuantityOne() {
        Order result = map(requestWith(item("SKU-004", "Webcam", 1, "42.42")));

        assertThat(result.totalAmount()).isEqualByComparingTo("42.42");
    }

    // U7
    @Test
    void toDomainComputesZeroTotalWhenUnitPriceIsZero() {
        Order result = map(requestWith(item("SKU-FREE", "Free sticker", 5, "0.00")));

        // 5 * 0.00 = 0
        assertThat(result.totalAmount()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(result.items().get(0).unitPrice()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    // U7
    @Test
    void toDomainIgnoresZeroPricedItemInMixedOrder() {
        PartnerOrderRequest request = requestWith(
                item("SKU-001", "Keyboard", 2, "25.00"),
                item("SKU-FREE", "Free sticker", 10, "0.00")
        );

        Order result = map(request);

        // Free item adds nothing, but is still kept as a line
        assertThat(result.totalAmount()).isEqualByComparingTo("50.00");
        assertThat(result.items()).hasSize(2);
    }

    // U8
    @Test
    void toDomainComputesExactTotalWhereDoubleMultiplicationFails() {
        Order result = map(requestWith(item("SKU-PEN", "Pen", 3, "0.10")));

        assertThat(result.totalAmount()).isEqualByComparingTo("0.30");
    }

    // U8
    @Test
    void toDomainComputesExactTotalWhereDoubleAdditionFails() {
        PartnerOrderRequest request = requestWith(
                item("SKU-A", "Eraser", 1, "0.10"),
                item("SKU-B", "Pencil", 1, "0.20")
        );

        Order result = map(request);

        assertThat(result.totalAmount()).isEqualByComparingTo("0.30");
    }

    // U8
    @Test
    void toDomainDoesNotAccumulateRoundingErrorsOverManyItems() {
        List<PartnerItem> items = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            items.add(item("SKU-" + i, "Item " + i, 1, "0.10"));
        }
        PartnerOrderRequest request =
                new PartnerOrderRequest("partner-order-123", buyer(), items, "source-1");

        Order result = map(request);

        assertThat(result.totalAmount()).isEqualByComparingTo("1.00");
    }

    // U25
    @Test
    void toDomainComputesExactTotalForLargeValues() {
        PartnerOrderRequest request = requestWith(
                item("SKU-BULK", "Server", 1000, "9999.99"),
                item("SKU-CENT", "Screw", 1, "0.01")
        );

        Order result = map(request);

        assertThat(result.totalAmount()).isEqualByComparingTo("9999990.01");
    }

    // toResponse

    // U1, U2, U3
    @Test
    void toResponseEchoesItems() {
        Order order = new Order(
                ORDER_ID,
                "partner-order-123",
                "customer-456",
                OrderStatus.IMPORTED,
                new BigDecimal("65.50"),
                CREATED_AT,
                List.of(
                        new OrderItem("SKU-001", "Keyboard", 2, new BigDecimal("25.00")),
                        new OrderItem("SKU-002", "Mouse", 1, new BigDecimal("15.50"))
                )
        );

        OrderResponse result = mapper.toResponse(order);

        // Assert that order fields are copied
        assertThat(result.orderId()).isEqualTo(ORDER_ID);
        assertThat(result.externalOrderId()).isEqualTo("partner-order-123");
        assertThat(result.customerId()).isEqualTo("customer-456");
        assertThat(result.status()).isEqualTo(OrderStatus.IMPORTED);
        assertThat(result.totalAmount()).isEqualByComparingTo("65.50");
        assertThat(result.createdAt()).isEqualTo(order.createdAt());

        // Assert that items are copied to response DTOs
        assertThat(result.items()).containsExactly(
                new OrderItemResponse("SKU-001", "Keyboard", 2, new BigDecimal("25.00")),
                new OrderItemResponse("SKU-002", "Mouse", 1, new BigDecimal("15.50"))
        );
    }

    // U26
    @Test
    void toResponseCopiesTotalWithoutRecalculating() {
        // Stored total deliberately differs from the item sum
        // the response must echo the order's total, not recompute it
        Order order = new Order(
                ORDER_ID,
                "partner-order-123",
                "customer-456",
                OrderStatus.IMPORTED,
                new BigDecimal("99.99"),
                CREATED_AT,
                List.of(new OrderItem("SKU-001", "Keyboard", 1, new BigDecimal("10.00")))
        );

        OrderResponse result = mapper.toResponse(order);

        assertThat(result.totalAmount()).isEqualByComparingTo("99.99");
    }

    // U27
    @Test
    void toResponseHandlesZeroTotalAndZeroPricedItem() {
        Order order = new Order(
                ORDER_ID,
                "partner-order-123",
                "customer-456",
                OrderStatus.IMPORTED,
                new BigDecimal("0.00"),
                CREATED_AT,
                List.of(new OrderItem("SKU-FREE", "Free sticker", 5, new BigDecimal("0.00")))
        );

        OrderResponse result = mapper.toResponse(order);

        assertThat(result.totalAmount()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(result.items()).containsExactly(
                new OrderItemResponse("SKU-FREE", "Free sticker", 5, new BigDecimal("0.00"))
        );
    }

    // U28
    @Test
    void toDomainThenToResponseKeepsAllValues() {
        PartnerOrderRequest request = requestWith(
                item("SKU-001", "Keyboard", 2, "25.00"),
                item("SKU-002", "Mouse", 1, "15.50")
        );

        OrderResponse result = mapper.toResponse(map(request));

        assertThat(result.orderId()).isEqualTo(ORDER_ID);
        assertThat(result.externalOrderId()).isEqualTo(request.partnerOrderId());
        assertThat(result.customerId()).isEqualTo("customer-456");
        assertThat(result.status()).isEqualTo(OrderStatus.IMPORTED);
        assertThat(result.totalAmount()).isEqualByComparingTo("65.50");
        assertThat(result.createdAt()).isEqualTo(CREATED_AT);
        assertThat(result.items()).containsExactly(
                new OrderItemResponse("SKU-001", "Keyboard", 2, new BigDecimal("25.00")),
                new OrderItemResponse("SKU-002", "Mouse", 1, new BigDecimal("15.50"))
        );
    }
}