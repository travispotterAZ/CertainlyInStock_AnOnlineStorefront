package com.certainlyinstock.order_service.exception;

import java.util.List;

import org.springframework.http.HttpStatus;

/**
 * Checkout refused before anything was saved: 400 for an empty cart, 409 when items are out of
 * stock, not for sale, or no longer exist. {@code problems} lists each reason, one per item.
 */
public class CheckoutRejectedException extends RuntimeException {

	private final HttpStatus status;
	private final List<String> problems;

	private CheckoutRejectedException(HttpStatus status, String message, List<String> problems) {
		super(message);
		this.status = status;
		this.problems = List.copyOf(problems);
	}

	public static CheckoutRejectedException emptyCart(Long userId) {
		return new CheckoutRejectedException(HttpStatus.BAD_REQUEST, "Cart of user " + userId + " is empty",
				List.of());
	}

	public static CheckoutRejectedException unavailable(List<String> problems) {
		return new CheckoutRejectedException(HttpStatus.CONFLICT, "Some items cannot be ordered", problems);
	}

	public HttpStatus getStatus() {
		return status;
	}

	public List<String> getProblems() {
		return problems;
	}
}
