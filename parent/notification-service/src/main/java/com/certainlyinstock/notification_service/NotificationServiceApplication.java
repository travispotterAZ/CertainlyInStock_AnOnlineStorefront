package com.certainlyinstock.notification_service;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Listens for OrderPlaced messages on the orders.placed JMS topic (durable subscription
 * "notification-service") and emails the customer an order confirmation.
 */
@SpringBootApplication
public class NotificationServiceApplication {

	public static void main(String[] args) {
		SpringApplication.run(NotificationServiceApplication.class, args);
	}
}
