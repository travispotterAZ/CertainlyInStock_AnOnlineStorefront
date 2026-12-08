package com.certainlyinstock.notification_service.messaging;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * This service's copy of the OrderPlaced message published by order-service. Only the JSON
 * shape and the type id "OrderPlaced" are shared; there is no common jar. Unknown JSON fields
 * are ignored, so order-service can add fields without breaking this consumer.
 */
public record OrderPlacedEvent(String eventId, Long orderId, Long userId, String customerEmail,
		String customerName, List<Item> items, BigDecimal total, Instant placedAt) {

	public record Item(Long productId, String category, Integer quantity, BigDecimal unitPrice) {

		public BigDecimal lineTotal() {
			return unitPrice == null || quantity == null ? BigDecimal.ZERO
					: unitPrice.multiply(BigDecimal.valueOf(quantity));
		}
	}
}
