package com.certainlyinstock.order_service.dto;

import java.math.BigDecimal;

/**
 * The fields order-service needs from product-service's product
 * ({@code GET /certainlyinstock/product-service/products/{pid}}). {@code status = false}
 * means the product is not for sale.
 */
public record ProductView(Integer pid, String category, BigDecimal price, Boolean status) {
}
