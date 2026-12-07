package com.certainlyinstock.product_service.repository;

import com.certainlyinstock.product_service.model.ProcessedOrderEvent;
import org.springframework.data.jpa.repository.JpaRepository;

/** OrderPlaced event ids whose stock decrement has been applied. */
public interface ProcessedOrderEventRepository extends JpaRepository<ProcessedOrderEvent, String> {
}
