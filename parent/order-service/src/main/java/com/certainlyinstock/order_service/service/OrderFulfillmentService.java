package com.certainlyinstock.order_service.service;

import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.certainlyinstock.order_service.entity.CustomerOrder;
import com.certainlyinstock.order_service.entity.Payment;
import com.certainlyinstock.order_service.messaging.StockShortageEvent;
import com.certainlyinstock.order_service.repository.CustomerOrderRepository;
import com.certainlyinstock.order_service.repository.OrderRepository;

/**
 * Applies what product-service reports after an order was placed. A StockShortage means some items
 * could not be covered, so the order becomes UNFULFILLED with a reason naming each item, e.g.
 * "Not enough stock: product 4 (ordered 3, available 1)". GET /api/orders/{id} shows both.
 * In the same transaction the order's COMPLETED payment becomes REFUNDED (payments are simulated,
 * so a refund is only a status change).
 *
 * Idempotent: an order that is already UNFULFILLED is left alone, so a redelivered or repeated
 * message changes nothing.
 */
@Service
public class OrderFulfillmentService {

    private static final Logger log = LoggerFactory.getLogger(OrderFulfillmentService.class);

    static final String PAYMENT_COMPLETED = "COMPLETED";
    static final String PAYMENT_REFUNDED = "REFUNDED";

    private final CustomerOrderRepository orders;
    private final OrderRepository payments;

    public OrderFulfillmentService(CustomerOrderRepository orders, OrderRepository payments) {
        this.orders = orders;
        this.payments = payments;
    }

    @Transactional
    public void markUnfulfilled(StockShortageEvent event) {
        CustomerOrder order = orders.findById(event.orderId()).orElse(null);
        if (order == null) {
            // Redelivering would not make the order appear, so no exception.
            log.warn("StockShortage {} names order {}, which does not exist; ignoring", event.eventId(),
                    event.orderId());
            return;
        }
        if (CustomerOrder.STATUS_UNFULFILLED.equals(order.getStatus())) {
            log.info("Order {} is already UNFULFILLED; ignoring StockShortage {}", order.getId(), event.eventId());
            return;
        }
        String reason = reason(event);
        order.markUnfulfilled(reason);
        log.warn("Order {} marked UNFULFILLED: {}", order.getId(), reason);
        for (Payment payment : payments.findByOrderId(order.getId())) {
            if (PAYMENT_COMPLETED.equals(payment.getStatus())) {
                payment.setStatus(PAYMENT_REFUNDED);
                log.info("Payment {} for order {} refunded ({})", payment.getId(), order.getId(), payment.getAmount());
            }
        }
    }

    static String reason(StockShortageEvent event) {
        if (event.shortages() == null || event.shortages().isEmpty()) {
            return "Not enough stock";
        }
        return event.shortages().stream()
                .map(s -> "product " + s.productId() + " (ordered " + s.requested() + ", available "
                        + s.available() + ")")
                .collect(Collectors.joining("; ", "Not enough stock: ", ""));
    }
}
