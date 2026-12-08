package com.certainlyinstock.order_service.messaging;

import java.time.Instant;
import java.util.List;

/**
 * This service's copy of the StockShortage message published by product-service when it could not
 * cover an order. No stock was taken; the order is marked UNFULFILLED and its payment refunded
 * here. Only the JSON shape and the type id "StockShortage" are shared.
 *
 * @param orderEventId the OrderPlaced message it answers
 * @param shortages    one entry per item that could not be covered in full
 */
public record StockShortageEvent(String eventId, Long orderId, String orderEventId, String customerEmail,
		String customerName, List<Shortage> shortages, Instant detectedAt) {

	/** {@code available} is the stock there was (0 if the product no longer has inventory). */
	public record Shortage(Long productId, Integer requested, Integer available) {
	}
}
