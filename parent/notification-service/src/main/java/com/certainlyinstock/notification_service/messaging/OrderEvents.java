package com.certainlyinstock.notification_service.messaging;

/** Names shared by every service that sends or receives order events (same values as order-service). */
public final class OrderEvents {

	/** JMS topic that order-service publishes {@link OrderPlacedEvent} to. */
	public static final String TOPIC = "orders.placed";

	/** This service's durable subscription to {@link #TOPIC}; Artemis shows it as a queue of this name. */
	public static final String SUBSCRIPTION = "notification-service";

	/** Logical type of the message, sent in the {@value #TYPE_ID_PROPERTY} message property. */
	public static final String TYPE_ID = "OrderPlaced";

	/** JMS message property that carries the type id, instead of a Java class name. */
	public static final String TYPE_ID_PROPERTY = "_type";

	/** JMS topic that product-service publishes {@link StockShortageEvent} to. */
	public static final String SHORTAGE_TOPIC = "orders.stock-shortage";

	/**
	 * This service's durable subscription to {@link #SHORTAGE_TOPIC}. Artemis names the queue after
	 * the subscription, so it must differ from {@link #SUBSCRIPTION}.
	 */
	public static final String SHORTAGE_SUBSCRIPTION = "notification-service.shortage";

	/** Logical type of {@link StockShortageEvent}. */
	public static final String SHORTAGE_TYPE_ID = "StockShortage";

	private OrderEvents() {
	}
}
