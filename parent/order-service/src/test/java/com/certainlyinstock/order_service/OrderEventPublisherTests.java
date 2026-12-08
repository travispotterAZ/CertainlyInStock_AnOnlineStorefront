package com.certainlyinstock.order_service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.jms.UncategorizedJmsException;
import org.springframework.jms.core.JmsTemplate;

import com.certainlyinstock.order_service.messaging.OrderEventPublisher;
import com.certainlyinstock.order_service.messaging.OrderPlacedEvent;

/** A broker failure after the order is saved is logged, never thrown back at the customer. */
class OrderEventPublisherTests {

	private final OrderPlacedEvent event = new OrderPlacedEvent("e-1", 42L, 1L, "c@example.com", "Casey",
			List.of(new OrderPlacedEvent.Item(5L, "Shoes", 1, new BigDecimal("9.99"))), new BigDecimal("9.99"),
			Instant.now());

	@Test
	void sendsTheEventToTheOrdersPlacedTopic() {
		JmsTemplate jmsTemplate = mock(JmsTemplate.class);

		new OrderEventPublisher(jmsTemplate).publish(event);

		verify(jmsTemplate).convertAndSend("orders.placed", event);
	}

	@Test
	void brokerFailureIsLoggedNotThrown() {
		JmsTemplate jmsTemplate = mock(JmsTemplate.class);
		doThrow(new UncategorizedJmsException("broker down")).when(jmsTemplate)
				.convertAndSend(eq("orders.placed"), any(Object.class));

		assertThatCode(() -> new OrderEventPublisher(jmsTemplate).publish(event)).doesNotThrowAnyException();
	}
}
