package com.certainlyinstock.notification_service.service;

import java.util.Map;

import org.springframework.stereotype.Component;

import com.certainlyinstock.notification_service.messaging.OrderPlacedEvent;

import jakarta.mail.MessagingException;

/** The order confirmation: an HTML email rendered from {@code templates/mail/order-confirmation.html}. */
@Component
public class OrderConfirmationEmail {

	static final String TEMPLATE = "mail/order-confirmation";

	private final HtmlEmailSender sender;

	public OrderConfirmationEmail(HtmlEmailSender sender) {
		this.sender = sender;
	}

	public String subject(OrderPlacedEvent event) {
		return "Your CertainlyInStock order #" + event.orderId() + " is confirmed";
	}

	public void send(OrderPlacedEvent event) throws MessagingException {
		sender.send(event.customerEmail(), subject(event), TEMPLATE, Map.of(
				"order", event,
				"placedAt", event.placedAt() == null ? "" : HtmlEmailSender.DATE_TIME.format(event.placedAt())));
	}
}
