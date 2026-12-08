package com.certainlyinstock.product_service.model;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * An OrderPlaced message whose stock decrement has been applied (the
 * {@code processed_order_event} table in database/product.sql). Saved in the same transaction
 * as the decrement, so a redelivered message is recognised and skipped. The shortages are kept
 * so a redelivery can send the StockShortage message again.
 */
@Entity
@Table(name = "processed_order_event")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProcessedOrderEvent {

    @Id
    @Column(name = "event_id", length = 64)
    private String eventId;

    @Column(name = "order_id", nullable = false)
    private Long orderId;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    /** Items that could not be covered, "productId:requested:available,..."; null if none. */
    @Column(name = "shortages", length = 1000)
    private String shortages;
}
