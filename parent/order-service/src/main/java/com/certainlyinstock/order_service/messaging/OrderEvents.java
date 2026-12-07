package com.certainlyinstock.order_service.messaging;

/** Names shared by every service that sends or receives order events. */
public final class OrderEvents {

	/** JMS topic for {@link OrderPlacedEvent}; each consumer has its own durable subscription. */
	public static final String TOPIC = "orders.placed";

	/** Logical type of the message, sent in the {@value #TYPE_ID_PROPERTY} message property. */
	public static final String TYPE_ID = "OrderPlaced";

	/** JMS message property that carries the type id, instead of a Java class name. */
	public static final String TYPE_ID_PROPERTY = "_type";

	private OrderEvents() {
	}
}
