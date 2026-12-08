package com.certainlyinstock.order_service.dto;

/** product-service's stock level ({@code GET /certainlyinstock/product-service/products/{pid}/stock}). */
public record StockView(Integer pid, Integer qty, Boolean backorder) {
}
