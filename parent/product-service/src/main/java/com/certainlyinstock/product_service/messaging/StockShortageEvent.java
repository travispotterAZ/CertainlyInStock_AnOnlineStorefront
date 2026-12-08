package com.certainlyinstock.product_service.messaging;

import java.time.Instant;
import java.util.List;

/**
 * Sent to the orders.stock-shortage topic when an OrderPlaced message asked for more than the
 * stock held. No stock was taken for the order. order-service marks it UNFULFILLED and refunds it;
 * notification-service emails the customer (address and name copied from OrderPlaced).
 *
 * @param eventId      unique per message, so a consumer can recognise a redelivery
 * @param orderEventId the OrderPlaced message this answers
 * @param shortages    one entry per item that could not be covered in full
 */
public record StockShortageEvent(String eventId, Long orderId, String orderEventId, String customerEmail,
        String customerName, List<Shortage> shortages, Instant detectedAt) {

    /** {@code available} is the stock there was (0 if the product no longer has inventory). */
    public record Shortage(Long productId, Integer requested, Integer available) {
    }
}
