package com.certainlyinstock.product_service.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Stock level for one product (the {@code inventory} table in database/product.sql).
 * Shares the product's id; every product gets a row when it is created.
 *
 * {@code backorder = true} means the product may still be ordered when {@code qty}
 * is not enough to cover the order.
 */
@Entity
@Table(name = "inventory")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Inventory {

    @Id
    @Column(name = "pid")
    private Integer pid;

    @Column(name = "qty")
    private Integer qty;

    @Column(name = "backorder")
    private Boolean backorder;
}
