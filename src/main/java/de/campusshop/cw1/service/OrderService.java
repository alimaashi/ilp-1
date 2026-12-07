package de.campusshop.cw1.service;

import de.campusshop.cw1.dto.OrderResponse;
import de.campusshop.cw1.dto.PartnerOrderRequest;
import de.campusshop.cw1.exception.DuplicateOrderException;
import de.campusshop.cw1.exception.OrderNotFoundException;
import de.campusshop.cw1.mapper.OrderMapper;
import de.campusshop.cw1.model.Order;
import de.campusshop.cw1.repository.OrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

/**
 * Coordinates order import, lookup and deletion. Business rules (id generation,
 * duplicate detection, status assignment) live here, not in the controller.
 *
 * for you via constructor injection.
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final OrderRepository repository;
    private final OrderMapper mapper;
    private final Clock clock;

    public OrderService(OrderRepository repository, OrderMapper mapper, Clock clock) {
        this.repository = repository;
        this.mapper = mapper;
        this.clock = clock;
    }

    public OrderResponse importOrder(PartnerOrderRequest request) {
        if (repository.existsByExternalOrderId(request.partnerOrderId())) {
            log.warn("Order with same partner ID ({}) already exists", request.partnerOrderId());
            throw new DuplicateOrderException(request.partnerOrderId());
        }
        String orderId = UUID.randomUUID().toString();
        Order order = mapper.toDomain(request, orderId, clock.instant());
        repository.save(order);
        log.info("Successfully imported order with partner ID {} with order ID {}", request.partnerOrderId(), order.orderId());
        return mapper.toResponse(order);
    }

    /**
     * Return all stored orders as response DTOs.
     */
    public List<OrderResponse> findAll() {
        return repository.findAll()
                .stream()
                .map(mapper::toResponse)
                .toList();
    }

    /**
     * Return one order by id, or throw OrderNotFoundException.
     */
    public OrderResponse findById(String orderId) {
        return repository.findById(orderId)
                .map(mapper::toResponse)
                .orElseThrow(() ->
                        new OrderNotFoundException(orderId));
    }

    /**
     * Return all orders for a customer (an empty list is valid).
     */
    public List<OrderResponse> findByCustomerId(String customerId) {
        return repository.findByCustomerId(customerId)
                .stream()
                .map(mapper::toResponse)
                .toList();
    }

    /**
     * Delete an order by id, or throw OrderNotFoundException.
     */
    public void deleteById(String orderId) {
        boolean deleted = repository.deleteById(orderId);

        if (!deleted) {
            throw new OrderNotFoundException(orderId);
        }
    }
}