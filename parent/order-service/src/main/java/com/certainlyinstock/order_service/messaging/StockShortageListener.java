package com.certainlyinstock.order_service.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jms.annotation.JmsListener;
import org.springframework.stereotype.Component;

import com.certainlyinstock.order_service.config.JmsConfig;
import com.certainlyinstock.order_service.service.OrderFulfillmentService;

/** Marks orders UNFULFILLED when product-service reports a StockShortage. */
@Component
public class StockShortageListener {

	private static final Logger log = LoggerFactory.getLogger(StockShortageListener.class);

	private final OrderFulfillmentService fulfillmentService;

	public StockShortageListener(OrderFulfillmentService fulfillmentService) {
		this.fulfillmentService = fulfillmentService;
	}

	@JmsListener(destination = OrderEvents.SHORTAGE_TOPIC, subscription = OrderEvents.SHORTAGE_SUBSCRIPTION,
			containerFactory = JmsConfig.SHORTAGE_LISTENER_FACTORY)
	public void onStockShortage(StockShortageEvent event) {
		log.info("Received StockShortage for order {} (event {})", event.orderId(), event.eventId());
		fulfillmentService.markUnfulfilled(event);
	}
}
