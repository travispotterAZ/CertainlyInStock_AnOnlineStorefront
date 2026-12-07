package com.certainlyinstock.notification_service.service;

import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

import com.certainlyinstock.notification_service.messaging.OrderPlacedEvent;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;

/**
 * Builds and sends the order confirmation: an HTML email rendered from
 * {@code templates/mail/order-confirmation.html}. The SMTP server comes from
 * {@code spring.mail.*} (Mailpit in development).
 */
@Component
public class OrderConfirmationEmail {

	static final String TEMPLATE = "mail/order-confirmation";
	private static final DateTimeFormatter PLACED_AT =
			DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

	private final JavaMailSender mailSender;
	private final ITemplateEngine templateEngine;
	private final String from;

	public OrderConfirmationEmail(JavaMailSender mailSender, ITemplateEngine templateEngine,
			@Value("${notification.mail.from:no-reply@certainlyinstock.local}") String from) {
		this.mailSender = mailSender;
		this.templateEngine = templateEngine;
		this.from = from;
	}

	public String subject(OrderPlacedEvent event) {
		return "Your CertainlyInStock order #" + event.orderId() + " is confirmed";
	}

	public String renderHtml(OrderPlacedEvent event) {
		Context context = new Context();
		context.setVariable("order", event);
		context.setVariable("placedAt", event.placedAt() == null ? "" : PLACED_AT.format(event.placedAt()));
		return templateEngine.process(TEMPLATE, context);
	}

	public void send(OrderPlacedEvent event) throws MessagingException {
		MimeMessage message = mailSender.createMimeMessage();
		MimeMessageHelper helper = new MimeMessageHelper(message, StandardCharsets.UTF_8.name());
		helper.setFrom(from);
		helper.setTo(event.customerEmail());
		helper.setSubject(subject(event));
		helper.setText(renderHtml(event), true);
		mailSender.send(message);
	}
}
