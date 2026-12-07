package com.certainlyinstock.product_service.controller;

import com.certainlyinstock.product_service.dto.StockRequest;
import com.certainlyinstock.product_service.model.Inventory;
import com.certainlyinstock.product_service.service.InventoryService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Stock levels. Reading is public like the rest of the catalog (SecurityConfig permits GET on
 * /products/**), so the storefront and order-service's checkout can both check availability.
 * Changing stock is ADMIN-only.
 */
@RestController
@RequestMapping("/certainlyinstock/product-service/products/{pid}/stock")
public class InventoryController {

    private final InventoryService service;

    public InventoryController(InventoryService service) {
        this.service = service;
    }

    @GetMapping
    public Inventory getStock(@PathVariable int pid) {
        return service.getStock(pid);
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping
    public Inventory setStock(@PathVariable int pid, @RequestBody StockRequest request) {
        return service.setStock(pid, request);
    }
}
