package com.certainlyinstock.notification_service.controller;

import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.certainlyinstock.notification_service.dto.NotificationResponse;
import com.certainlyinstock.notification_service.service.NotificationService;

/** Read-only view of sent order emails (for support staff and the Postman demo). */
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

	/**
	 * The emails sent about one order, oldest first: the confirmation, then possibly "unfulfilled".
	 * An admin sees every order's emails; a customer only those sent to their own token's email.
	 */
	@PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
	@GetMapping("/order/{orderId}")
	public List<NotificationResponse> findByOrderId(@PathVariable Long orderId, Authentication authentication) {
		return service.findByOrderId(orderId, isAdmin(authentication) ? null : callerEmail(authentication));
	}

	private static boolean isAdmin(Authentication authentication) {
		return authentication.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
	}

	/** The token's email claim; "" if it has none, which matches no recipient. */
	private static String callerEmail(Authentication authentication) {
		String email = authentication.getPrincipal() instanceof Jwt jwt ? jwt.getClaimAsString("email") : null;
		return email != null ? email : "";
	}
}
