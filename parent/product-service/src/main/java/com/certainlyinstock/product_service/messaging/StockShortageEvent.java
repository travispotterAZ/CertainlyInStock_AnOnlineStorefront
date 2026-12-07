package com.certainlyinstock.product_service.messaging;

import java.time.Instant;
import java.util.List;

/**
 * Sent to the orders.stock-shortage topic when an OrderPlaced message asked for more than the
 * stock held. Those items' stock was set to 0; order-service marks the order UNFULFILLED.
 *
 * @param eventId      unique per message, so a consumer can recognise a redelivery
 * @param orderEventId the OrderPlaced message this answers
 * @param shortages    one entry per item that could not be covered in full
 */
public record StockShortageEvent(String eventId, Long orderId, String orderEventId, List<Shortage> shortages,
        Instant detectedAt) {

    /** {@code available} is the stock there was (0 if the product no longer has inventory). */
    public record Shortage(Long productId, Integer requested, Integer available) {
    }
}
