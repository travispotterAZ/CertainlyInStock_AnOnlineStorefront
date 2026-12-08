package com.certainlyinstock.product_service.repository;

import java.util.Optional;

import com.certainlyinstock.product_service.model.Inventory;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Stock levels, keyed by product id. */
public interface InventoryRepository extends JpaRepository<Inventory, Integer> {

    /** Loads a stock row and locks it (SELECT ... FOR UPDATE) until the transaction ends. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Inventory i where i.pid = :pid")
    Optional<Inventory> findByIdForUpdate(@Param("pid") Integer pid);
}
