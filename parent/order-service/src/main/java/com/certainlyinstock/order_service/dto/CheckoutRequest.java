package com.certainlyinstock.order_service.dto;

/** Optional body of {@code POST /api/orders/checkout/{userId}}. */
public record CheckoutRequest(String paymentMethod) {

    public static final String DEFAULT_PAYMENT_METHOD = "CARD";

    public String paymentMethodOrDefault() {
        return paymentMethod == null || paymentMethod.isBlank() ? DEFAULT_PAYMENT_METHOD : paymentMethod;
    }
}
