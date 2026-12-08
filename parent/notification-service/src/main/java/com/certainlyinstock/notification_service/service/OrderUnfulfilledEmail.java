package com.certainlyinstock.notification_service.service;

import java.util.Map;

import org.springframework.stereotype.Component;

import com.certainlyinstock.notification_service.messaging.StockShortageEvent;

import jakarta.mail.MessagingException;

/**
 * Tells the customer their order could not be fulfilled and was refunded: an HTML email rendered
 * from {@code templates/mail/order-unfulfilled.html}, listing the items that were short.
 */
@Component
public class OrderUnfulfilledEmail {

	static final String TEMPLATE = "mail/order-unfulfilled";

	private final HtmlEmailSender sender;

	public OrderUnfulfilledEmail(HtmlEmailSender sender) {
		this.sender = sender;
	}

	public String subject(StockShortageEvent event) {
		return "We couldn't fulfil your CertainlyInStock order #" + event.orderId();
	}

	public void send(StockShortageEvent event) throws MessagingException {
		sender.send(event.customerEmail(), subject(event), TEMPLATE, Map.of("shortage", event));
	}
}
