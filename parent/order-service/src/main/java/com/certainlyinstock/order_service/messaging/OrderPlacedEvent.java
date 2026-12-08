package com.certainlyinstock.order_service.messaging;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.certainlyinstock.order_service.entity.CustomerOrder;

/**
 * Sent to the {@value OrderEvents#TOPIC} topic once an order has been saved. This is the
 * message contract shared with notification-service (sends the confirmation email) and
 * product-service (decrements stock). They each keep their own copy of this record; the JSON
 * shape and the type id {@value OrderEvents#TYPE_ID} are what must stay in step, not the class.
 *
 * {@code eventId} is unique per message, so consumers can recognise a redelivered message.
 */
public record OrderPlacedEvent(String eventId, Long orderId, Long userId, String customerEmail,
		String customerName, List<Item> items, BigDecimal total, Instant placedAt) {

	public record Item(Long productId, String category, Integer quantity, BigDecimal unitPrice) {
	}

	public static OrderPlacedEvent from(CustomerOrder order) {
		List<Item> items = order.getItems().stream()
				.map(item -> new Item(item.getProductId(), item.getCategory(), item.getQuantity(),
						item.getUnitPrice()))
				.toList();
		return new OrderPlacedEvent(UUID.randomUUID().toString(), order.getId(), order.getUserId(),
				order.getCustomerEmail(), order.getCustomerName(), items, order.getTotal(), order.getCreatedAt());
	}
}
