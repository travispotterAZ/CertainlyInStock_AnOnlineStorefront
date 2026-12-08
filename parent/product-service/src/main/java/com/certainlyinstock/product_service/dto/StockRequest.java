package com.certainlyinstock.product_service.dto;

/**
 * Body of {@code PUT /products/{pid}/stock}. {@code qty} is required and may not be negative;
 * {@code backorder} defaults to false when omitted.
 */
public record StockRequest(Integer qty, Boolean backorder) {
}
