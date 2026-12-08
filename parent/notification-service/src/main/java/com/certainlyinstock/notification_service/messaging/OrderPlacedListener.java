package com.certainlyinstock.notification_service.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jms.annotation.JmsListener;
import org.springframework.stereotype.Component;

import com.certainlyinstock.notification_service.config.JmsConfig;
import com.certainlyinstock.notification_service.service.NotificationService;

/**
 * Receives OrderPlaced from the orders.placed topic on the durable subscription
 * "notification-service". An exception thrown from here rolls the message back, so Artemis
 * redelivers it.
 */
@Component
public class OrderPlacedListener {

	private static final Logger log = LoggerFactory.getLogger(OrderPlacedListener.class);

	private final NotificationService notificationService;

	public OrderPlacedListener(NotificationService notificationService) {
		this.notificationService = notificationService;
	}

	@JmsListener(destination = OrderEvents.TOPIC, subscription = OrderEvents.SUBSCRIPTION,
			containerFactory = JmsConfig.ORDER_EVENTS_LISTENER_FACTORY)
	public void onOrderPlaced(OrderPlacedEvent event) {
		log.info("Received {} for order {} (event {})", OrderEvents.TYPE_ID, event.orderId(), event.eventId());
		notificationService.sendOrderConfirmation(event);
	}
}
