package com.certainlyinstock.order_service.messaging;

/** Names shared by every service that sends or receives order events. */
public final class OrderEvents {

	/** JMS topic for {@link OrderPlacedEvent}; each consumer has its own durable subscription. */
	public static final String TOPIC = "orders.placed";

	/** Logical type of the message, sent in the {@value #TYPE_ID_PROPERTY} message property. */
	public static final String TYPE_ID = "OrderPlaced";

	/** JMS message property that carries the type id, instead of a Java class name. */
	public static final String TYPE_ID_PROPERTY = "_type";

	/**
	 * JMS topic product-service publishes {@link StockShortageEvent} to when it could not cover an
	 * order. This service marks the order UNFULFILLED.
	 */
	public static final String SHORTAGE_TOPIC = "orders.stock-shortage";

	/** Logical type of {@link StockShortageEvent}. */
	public static final String SHORTAGE_TYPE_ID = "StockShortage";

	/** This service's durable subscription on {@link #SHORTAGE_TOPIC}; Artemis shows it as a queue. */
	public static final String SHORTAGE_SUBSCRIPTION = "order-service";

	private OrderEvents() {
	}
}
