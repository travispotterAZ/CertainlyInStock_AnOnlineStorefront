package com.certainlyinstock.notification_service.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jms.annotation.JmsListener;
import org.springframework.stereotype.Component;

import com.certainlyinstock.notification_service.config.JmsConfig;
import com.certainlyinstock.notification_service.service.NotificationService;

/** Emails the customer when product-service could not fulfil their order (StockShortage). */
@Component
public class StockShortageListener {

	private static final Logger log = LoggerFactory.getLogger(StockShortageListener.class);

	private final NotificationService notificationService;

	public StockShortageListener(NotificationService notificationService) {
		this.notificationService = notificationService;
	}

	@JmsListener(destination = OrderEvents.SHORTAGE_TOPIC, subscription = OrderEvents.SHORTAGE_SUBSCRIPTION,
			containerFactory = JmsConfig.ORDER_EVENTS_LISTENER_FACTORY)
	public void onStockShortage(StockShortageEvent event) {
		log.info("Received StockShortage for order {} (event {})", event.orderId(), event.eventId());
		notificationService.sendOrderUnfulfilled(event);
	}
}
