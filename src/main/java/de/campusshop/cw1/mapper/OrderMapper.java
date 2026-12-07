package de.campusshop.cw1.mapper;

import de.campusshop.cw1.dto.OrderItemResponse;
import de.campusshop.cw1.dto.OrderResponse;
import de.campusshop.cw1.dto.PartnerItem;
import de.campusshop.cw1.dto.PartnerOrderRequest;
import de.campusshop.cw1.model.Order;
import de.campusshop.cw1.model.OrderItem;
import de.campusshop.cw1.model.OrderStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Manual mapper that keeps transformation logic out of the controller and service.
 * (Week 2 shows both manual and MapStruct mappers; a manual mapper is clearer here
 * because the total is computed.)
 *
 *
 */
@Component
public class OrderMapper {
    public Order toDomain(
            PartnerOrderRequest request,
            String orderId,
            Instant createdAt) {

        List<OrderItem> items = request.items().stream()
                .map(item -> new OrderItem(
                        item.sku(),
                        item.name(),
                        item.quantity(),
                        item.unitPrice()))
                .toList();

        BigDecimal totalAmount = items.stream()
                .map(item -> item.unitPrice()
                        .multiply(BigDecimal.valueOf(item.quantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return new Order(
                orderId,
                request.partnerOrderId(),
                request.buyer().id(),
                OrderStatus.IMPORTED,
                totalAmount,
                createdAt,
                items
        );
    }

    /** Map an internal {@link Order} to its API response DTO. */
    public OrderResponse toResponse(Order order) {
        List<OrderItemResponse> itemResponses = order.items().stream()
                .map(item -> new OrderItemResponse(
                        item.sku(),
                        item.name(),
                        item.quantity(),
                        item.unitPrice()))
                .toList();

        return new OrderResponse(
                order.orderId(),
                order.externalOrderId(),
                order.customerId(),
                order.status(),
                order.totalAmount(),
                order.createdAt(),
                itemResponses
        );
    }

}
