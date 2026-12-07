package com.certainlyinstock.order_service.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.certainlyinstock.order_service.entity.CustomerOrder;
import com.certainlyinstock.order_service.entity.OrderItem;

/** An order as returned by the /api/orders endpoints. */
public record OrderResponse(Long id, Long userId, String customerEmail, String customerName, String status,
        String statusReason, BigDecimal total, Instant createdAt, List<Item> items) {

    public record Item(Long productId, String category, Integer quantity, BigDecimal unitPrice,
            BigDecimal lineTotal) {

        static Item from(OrderItem item) {
            return new Item(item.getProductId(), item.getCategory(), item.getQuantity(), item.getUnitPrice(),
                    item.getLineTotal());
        }
    }

    public static OrderResponse from(CustomerOrder order) {
        return new OrderResponse(order.getId(), order.getUserId(), order.getCustomerEmail(),
                order.getCustomerName(), order.getStatus(), order.getStatusReason(), order.getTotal(), order.getCreatedAt(),
                order.getItems().stream().map(Item::from).toList());
    }
}
