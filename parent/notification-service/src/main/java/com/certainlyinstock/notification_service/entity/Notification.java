package com.certainlyinstock.notification_service.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * One email about an order. There is at most one row per order and {@link Kind} (unique
 * constraint), so a redelivered message updates the same row instead of sending a second email.
 */
@Entity
@Table(name = "notifications", uniqueConstraints = @UniqueConstraint(name = "uk_notifications_order_kind",
		columnNames = { "order_id", "kind" }))
public class Notification {

	public enum Kind {
		/** Sent for OrderPlaced: the order was received. */
		ORDER_CONFIRMATION,
		/** Sent for StockShortage: the order could not be fulfilled and was refunded. */
		ORDER_UNFULFILLED
	}

	public enum Status {
		/** The email was handed to the mail server. */
		SENT,
		/** Sending failed; the message is redelivered and the attempt repeated. */
		FAILED,
		/** Nothing to send to (the order has no email address). Not retried. */
		SKIPPED
	}

	private static final int MAX_ERROR_LENGTH = 1000;

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false)
	private Long orderId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 32)
	private Kind kind;

	private String eventId;
	private String recipient;
	private String subject;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Status status;

	@Column(nullable = false)
	private int attempts;

	@Column(length = MAX_ERROR_LENGTH)
	private String lastError;

	@Column(nullable = false)
	private Instant createdAt;

	private Instant sentAt;

	protected Notification() {
	}

	public Notification(Long orderId, Kind kind, String eventId, String recipient, String subject) {
		this.orderId = orderId;
		this.kind = kind;
		this.eventId = eventId;
		this.recipient = recipient;
		this.subject = subject;
		this.status = Status.FAILED;
		this.createdAt = Instant.now();
	}

	public void recordAttempt() {
		attempts++;
	}

	public void markSent() {
		status = Status.SENT;
		sentAt = Instant.now();
		lastError = null;
	}

	public void markFailed(String error) {
		status = Status.FAILED;
		lastError = error == null || error.length() <= MAX_ERROR_LENGTH ? error : error.substring(0, MAX_ERROR_LENGTH);
	}

	public void markSkipped(String reason) {
		status = Status.SKIPPED;
		lastError = reason;
	}

	public Long getId() { return id; }
	public Long getOrderId() { return orderId; }
	public Kind getKind() { return kind; }
	public String getEventId() { return eventId; }
	public String getRecipient() { return recipient; }
	public String getSubject() { return subject; }
	public Status getStatus() { return status; }
	public int getAttempts() { return attempts; }
	public String getLastError() { return lastError; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getSentAt() { return sentAt; }
}
