package com.certainlyinstock.notification_service.dto;

import java.time.Instant;

import com.certainlyinstock.notification_service.entity.Notification;

/** A notification as returned by /api/notifications. */
public record NotificationResponse(Long id, Long orderId, Notification.Kind kind, String eventId,
		String recipient, String subject, Notification.Status status, int attempts, String lastError, Instant createdAt, Instant sentAt) {

	public static NotificationResponse from(Notification n) {
		return new NotificationResponse(n.getId(), n.getOrderId(), n.getKind(), n.getEventId(), n.getRecipient(), n.getSubject(),
				n.getStatus(), n.getAttempts(), n.getLastError(), n.getCreatedAt(), n.getSentAt());
	}
}
