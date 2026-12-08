package com.certainlyinstock.order_service.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.certainlyinstock.order_service.entity.Payment;

/**
 * Payments, stored in order_db's {@code payments} table. (Previously an in-memory map, so
 * payments were lost whenever order-service restarted; checkout needs the order and its
 * payment saved in one database transaction.)
 */
public interface OrderRepository extends JpaRepository<Payment, Long> {

    List<Payment> findByUserId(Long userId);

    List<Payment> findByOrderId(Long orderId);
}
