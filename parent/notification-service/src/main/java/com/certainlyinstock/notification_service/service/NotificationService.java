package com.certainlyinstock.notification_service.service;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.certainlyinstock.notification_service.dto.NotificationResponse;
import com.certainlyinstock.notification_service.entity.Notification;
import com.certainlyinstock.notification_service.messaging.OrderPlacedEvent;
import com.certainlyinstock.notification_service.repository.NotificationRepository;

import jakarta.mail.MessagingException;

/**
 * Sends one order confirmation per order and records the outcome.
 *
 * <ul>
 * <li>Already SENT (or SKIPPED) for this order: the message is a duplicate or redelivery, so
 * nothing is sent again.</li>
 * <li>No email address: recorded as SKIPPED. Redelivering would not help, so no exception.</li>
 * <li>Sending fails: recorded as FAILED with the error, then rethrown so the JMS message is
 * rolled back and Artemis redelivers it. The next attempt updates the same row.</li>
 * </ul>
 *
 * If the email goes out but saving SENT fails, the redelivery sends it again; a duplicate
 * email is preferred over a lost one.
 */
@Service
public class NotificationService {

	private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

	private final NotificationRepository repository;
	private final OrderConfirmationEmail email;

	public NotificationService(NotificationRepository repository, OrderConfirmationEmail email) {
		this.repository = repository;
		this.email = email;
	}

	public void sendOrderConfirmation(OrderPlacedEvent event) {
		Notification notification = repository.findByOrderId(event.orderId()).orElse(null);
		if (notification != null && notification.getStatus() != Notification.Status.FAILED) {
			log.info("Order {} already has a {} confirmation; ignoring event {}", event.orderId(),
					notification.getStatus(), event.eventId());
			return;
		}
		if (notification == null) {
			notification = new Notification(event.orderId(), event.eventId(), event.customerEmail(),
					email.subject(event));
		}

		if (event.customerEmail() == null || event.customerEmail().isBlank()) {
			notification.markSkipped("Order has no customer email address");
			repository.save(notification);
			log.warn("Order {} has no customer email address; no confirmation sent", event.orderId());
			return;
		}

		notification.recordAttempt();
		try {
			email.send(event);
		} catch (MailException | MessagingException e) {
			notification.markFailed(e.getMessage());
			repository.save(notification);
			log.warn("Attempt {} to email order {} confirmation to {} failed: {}", notification.getAttempts(),
					event.orderId(), event.customerEmail(), e.getMessage());
			throw new NotificationDeliveryException("Could not email confirmation for order " + event.orderId(), e);
		}
		notification.markSent();
		repository.save(notification);
		log.info("Emailed order {} confirmation to {} (attempt {})", event.orderId(), event.customerEmail(),
				notification.getAttempts());
	}

	public List<NotificationResponse> findAll() {
		return repository.findAllByOrderByCreatedAtDesc().stream().map(NotificationResponse::from).toList();
	}

	public NotificationResponse findByOrderId(Long orderId) {
		return repository.findByOrderId(orderId)
				.map(NotificationResponse::from)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
						"No notification for order " + orderId));
	}

	/** Thrown so the JMS listener's transaction rolls back and the message is redelivered. */
	public static class NotificationDeliveryException extends RuntimeException {
		public NotificationDeliveryException(String message, Throwable cause) {
			super(message, cause);
		}
	}
}
