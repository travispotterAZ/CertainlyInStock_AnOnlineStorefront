package com.certainlyinstock.order_service.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import com.certainlyinstock.order_service.entity.CustomerOrder;

/** Orders, always loaded together with their items. */
public interface CustomerOrderRepository extends JpaRepository<CustomerOrder, Long> {

    @Override
    @EntityGraph(attributePaths = "items")
    Optional<CustomerOrder> findById(Long id);

    @EntityGraph(attributePaths = "items")
    List<CustomerOrder> findByUserIdOrderByCreatedAtDesc(Long userId);

    @EntityGraph(attributePaths = "items")
    List<CustomerOrder> findAllByOrderByCreatedAtDesc();
}
