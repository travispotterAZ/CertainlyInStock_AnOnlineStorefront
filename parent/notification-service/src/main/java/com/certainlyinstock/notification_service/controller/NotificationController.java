package com.certainlyinstock.notification_service.controller;

import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.certainlyinstock.notification_service.dto.NotificationResponse;
import com.certainlyinstock.notification_service.service.NotificationService;

/** Read-only view of sent order confirmations (for support staff and the Postman demo). */
@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

	private final NotificationService service;

	public NotificationController(NotificationService service) {
		this.service = service;
	}

	@PreAuthorize("hasRole('ADMIN')")
	@GetMapping
	public List<NotificationResponse> findAll() {
		return service.findAll();
	}

	@PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
	@GetMapping("/order/{orderId}")
	public NotificationResponse findByOrderId(@PathVariable Long orderId) {
		return service.findByOrderId(orderId);
	}
}
