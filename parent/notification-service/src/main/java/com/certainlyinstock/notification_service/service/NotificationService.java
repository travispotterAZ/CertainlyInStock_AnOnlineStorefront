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
import com.certainlyinstock.notification_service.entity.Notification.Kind;
import com.certainlyinstock.notification_service.messaging.OrderPlacedEvent;
import com.certainlyinstock.notification_service.messaging.StockShortageEvent;
import com.certainlyinstock.notification_service.repository.NotificationRepository;

import jakarta.mail.MessagingException;

/**
 * Sends each order email at most once and records the outcome. There are two kinds:
 * {@link Kind#ORDER_CONFIRMATION} for OrderPlaced and {@link Kind#ORDER_UNFULFILLED} for
 * StockShortage. For each order and kind:
 *
 * <ul>
 * <li>Already SENT (or SKIPPED): the message is a duplicate or redelivery, so nothing is sent
 * again.</li>
 * <li>No email address: recorded as SKIPPED. Redelivering would not help, so no exception.</li>
 * <li>A confirmation for an order whose "unfulfilled" email was already handled is recorded as
 * SKIPPED, so the customer never gets "confirmed" after "cancelled".</li>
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
	private final OrderConfirmationEmail confirmationEmail;
	private final OrderUnfulfilledEmail unfulfilledEmail;

	public NotificationService(NotificationRepository repository, OrderConfirmationEmail confirmationEmail,
			OrderUnfulfilledEmail unfulfilledEmail) {
		this.repository = repository;
		this.confirmationEmail = confirmationEmail;
		this.unfulfilledEmail = unfulfilledEmail;
	}

	public void sendOrderConfirmation(OrderPlacedEvent event) {
		// The two topics are consumed in parallel, so the StockShortage can be handled first when
		// the confirmation is slow. A "confirmed" email after "we couldn't fulfil it" would only
		// confuse the customer, so it is skipped.
		boolean alreadyUnfulfilled = repository.findByOrderIdAndKind(event.orderId(), Kind.ORDER_UNFULFILLED)
				.isPresent();
		send(event.orderId(), Kind.ORDER_CONFIRMATION, event.eventId(), event.customerEmail(),
				confirmationEmail.subject(event), alreadyUnfulfilled ? UNFULFILLED_FIRST : null,
				() -> confirmationEmail.send(event));
	}

	public void sendOrderUnfulfilled(StockShortageEvent event) {
		send(event.orderId(), Kind.ORDER_UNFULFILLED, event.eventId(), event.customerEmail(),
				unfulfilledEmail.subject(event), null, () -> unfulfilledEmail.send(event));
	}

	static final String NO_EMAIL = "Order has no customer email address";
	static final String UNFULFILLED_FIRST = "Order could not be fulfilled; the customer was already told";

	@FunctionalInterface
	private interface Email {
		void send() throws MessagingException;
	}

	/** @param skipReason if not null, record SKIPPED with this reason instead of sending */
	private void send(Long orderId, Kind kind, String eventId, String recipient, String subject, String skipReason,
			Email email) {
		Notification notification = repository.findByOrderIdAndKind(orderId, kind).orElse(null);
		if (notification != null && notification.getStatus() != Notification.Status.FAILED) {
			log.info("Order {} already has a {} {}; ignoring event {}", orderId, notification.getStatus(), kind,
					eventId);
			return;
		}
		if (notification == null) {
			notification = new Notification(orderId, kind, eventId, recipient, subject);
		}

		if (skipReason == null && (recipient == null || recipient.isBlank())) {
			skipReason = NO_EMAIL;
		}
		if (skipReason != null) {
			notification.markSkipped(skipReason);
			repository.save(notification);
			log.warn("Order {}: no {} sent ({})", orderId, kind, skipReason);
			return;
		}

		notification.recordAttempt();
		try {
			email.send();
		} catch (MailException | MessagingException e) {
			notification.markFailed(e.getMessage());
			repository.save(notification);
			log.warn("Attempt {} to email order {} {} to {} failed: {}", notification.getAttempts(), orderId, kind,
					recipient, e.getMessage());
			throw new NotificationDeliveryException("Could not email " + kind + " for order " + orderId, e);
		}
		notification.markSent();
		repository.save(notification);
		log.info("Emailed order {} {} to {} (attempt {})", orderId, kind, recipient, notification.getAttempts());
	}

	public List<NotificationResponse> findAll() {
		return repository.findAllByOrderByCreatedAtDesc().stream().map(NotificationResponse::from).toList();
	}

	/** The order's emails, oldest first; 404 if there are none. */
	public List<NotificationResponse> findByOrderId(Long orderId) {
		List<NotificationResponse> found = repository.findByOrderIdOrderByCreatedAtAsc(orderId).stream()
				.map(NotificationResponse::from).toList();
		if (found.isEmpty()) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No notification for order " + orderId);
		}
		return found;
	}

	/** Thrown so the JMS listener's transaction rolls back and the message is redelivered. */
	public static class NotificationDeliveryException extends RuntimeException {
		public NotificationDeliveryException(String message, Throwable cause) {
			super(message, cause);
		}
	}
}
