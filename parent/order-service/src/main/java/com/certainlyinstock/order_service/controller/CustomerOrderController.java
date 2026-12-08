package com.certainlyinstock.order_service.controller;

import java.net.URI;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.certainlyinstock.order_service.dto.CheckoutRequest;
import com.certainlyinstock.order_service.dto.OrderResponse;
import com.certainlyinstock.order_service.exception.CheckoutRejectedException;
import com.certainlyinstock.order_service.service.CheckoutService;

/**
 * Checkout and order history. An admin can read every order; a customer only the orders placed
 * with their own token's email (each order stores it). The {@code userId} in the path is
 * cart-service's id and nothing links it to a token yet, so checkout itself can't check it (see
 * the README's "Who can call what").
 */
@RestController
@PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
@RequestMapping("/api/orders")
public class CustomerOrderController {

	private final CheckoutService checkoutService;

	public CustomerOrderController(CheckoutService checkoutService) {
		this.checkoutService = checkoutService;
	}

	/** Places an order from the user's cart. The body is optional: {@code {"paymentMethod":"CARD"}}. */
	@PostMapping("/checkout/{userId}")
	public ResponseEntity<OrderResponse> checkout(@PathVariable Long userId, @AuthenticationPrincipal Jwt jwt,
			@RequestBody(required = false) CheckoutRequest request) {
		OrderResponse order = checkoutService.checkout(userId, jwt, request);
		return ResponseEntity.created(URI.create("/api/orders/" + order.id())).body(order);
	}

	@GetMapping("/{id}")
	public OrderResponse getOrder(@PathVariable Long id, Authentication authentication) {
		return checkoutService.getOrder(id, ownerFilter(authentication));
	}

	@GetMapping("/user/{userId}")
	public List<OrderResponse> getOrdersForUser(@PathVariable Long userId, Authentication authentication) {
		return checkoutService.getOrdersForUser(userId, ownerFilter(authentication));
	}

	/** null for an admin (sees everything), otherwise the token's email ("" if it has none). */
	private static String ownerFilter(Authentication authentication) {
		boolean admin = authentication.getAuthorities().stream()
				.anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
		if (admin) {
			return null;
		}
		String email = authentication.getPrincipal() instanceof Jwt jwt ? jwt.getClaimAsString("email") : null;
		return email != null ? email : "";
	}

	@PreAuthorize("hasRole('ADMIN')")
	@GetMapping
	public List<OrderResponse> getAllOrders() {
		return checkoutService.getAllOrders();
	}

	/** 400 (empty cart) or 409 (items unavailable), with each problem listed. */
	@ExceptionHandler(CheckoutRejectedException.class)
	public ProblemDetail checkoutRejected(CheckoutRejectedException e) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(e.getStatus(), e.getMessage());
		problem.setTitle("Checkout rejected");
		if (!e.getProblems().isEmpty()) {
			problem.setProperty("problems", e.getProblems());
		}
		return problem;
	}

	/** cart-service or product-service answered with an error (for example 401/403): pass it on. */
	@ExceptionHandler(RestClientResponseException.class)
	public ProblemDetail downstreamError(RestClientResponseException e) {
		return ProblemDetail.forStatusAndDetail(e.getStatusCode(),
				"A service needed for checkout refused the request");
	}

	/** cart-service or product-service could not be reached or found in Eureka. */
	@ExceptionHandler(RestClientException.class)
	public ProblemDetail downstreamUnavailable(RestClientException e) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY,
				"A service needed for checkout is unavailable");
	}
}
