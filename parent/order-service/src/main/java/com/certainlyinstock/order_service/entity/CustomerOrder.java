package com.certainlyinstock.order_service.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

/**
 * An order placed at checkout. Named CustomerOrder because ORDER is a reserved word in SQL.
 * The customer's email and name are copied from their token at checkout, so the order
 * confirmation can be sent without asking user-service.
 */
@Entity
@Table(name = "customer_orders")
public class CustomerOrder {

    public static final String STATUS_PLACED = "PLACED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    private String customerEmail;
    private String customerName;

    @Column(nullable = false)
    private String status;

    @Column(nullable = false)
    private BigDecimal total;

    @Column(nullable = false)
    private Instant createdAt;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id")
    private List<OrderItem> items = new ArrayList<>();

    protected CustomerOrder() {
    }

    public CustomerOrder(Long userId, String customerEmail, String customerName) {
        this.userId = userId;
        this.customerEmail = customerEmail;
        this.customerName = customerName;
        this.status = STATUS_PLACED;
        this.total = BigDecimal.ZERO;
        this.createdAt = Instant.now();
    }

    /** Adds a line and keeps {@link #getTotal()} in step. */
    public void addItem(OrderItem item) {
        item.setOrder(this);
        items.add(item);
        total = total.add(item.getLineTotal());
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public String getCustomerEmail() { return customerEmail; }
    public String getCustomerName() { return customerName; }
    public String getStatus() { return status; }
    public BigDecimal getTotal() { return total; }
    public Instant getCreatedAt() { return createdAt; }
    public List<OrderItem> getItems() { return items; }
}
