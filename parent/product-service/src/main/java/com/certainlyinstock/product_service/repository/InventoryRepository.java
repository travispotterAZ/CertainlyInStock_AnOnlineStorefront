package com.certainlyinstock.product_service.repository;

import com.certainlyinstock.product_service.model.Inventory;
import org.springframework.data.jpa.repository.JpaRepository;

/** Stock levels, keyed by product id. */
public interface InventoryRepository extends JpaRepository<Inventory, Integer> {
}
