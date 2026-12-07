package com.certainlyinstock.notification_service.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.certainlyinstock.notification_service.entity.Notification;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

	Optional<Notification> findByOrderId(Long orderId);

	List<Notification> findAllByOrderByCreatedAtDesc();
}
