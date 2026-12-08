package com.certainlyinstock.product_service.messaging;

/** Names shared with order-service for the OrderPlaced and StockShortage messages. */
public final class OrderEvents {

    /** Topic order-service publishes OrderPlaced to after a checkout commits. */
    public static final String TOPIC = "orders.placed";

    /** This service's durable subscription on {@link #TOPIC}; Artemis shows it as a queue. */
    public static final String SUBSCRIPTION = "inventory";

    /** Logical type name sent in the {@link #TYPE_ID_PROPERTY} message property. */
    public static final String TYPE_ID = "OrderPlaced";
    public static final String TYPE_ID_PROPERTY = "_type";

    /**
     * Topic this service publishes {@link StockShortageEvent} to when an order asked for more
     * than the stock held. order-service marks the order UNFULFILLED; notification-service emails
     * the customer.
     */
    public static final String SHORTAGE_TOPIC = "orders.stock-shortage";

    /** Logical type name of {@link StockShortageEvent}. */
    public static final String SHORTAGE_TYPE_ID = "StockShortage";

    private OrderEvents() {
    }
}
