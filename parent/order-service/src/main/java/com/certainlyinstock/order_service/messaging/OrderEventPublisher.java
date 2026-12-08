package com.certainlyinstock.order_service.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jms.JmsException;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Sends {@link OrderPlacedEvent} to the JMS topic, but only after the transaction that saved
 * the order has committed. CheckoutService raises the event inside that transaction; Spring
 * holds it until the commit and drops it on rollback, so no message ever announces an order
 * that was not saved.
 *
 * If the broker is unreachable at that moment, the order stands (it is already saved and
 * paid) and the failure is logged; the message is lost. A transactional outbox would close
 * that gap and is out of scope for this phase.
 */
@Component
public class OrderEventPublisher {

	private static final Logger log = LoggerFactory.getLogger(OrderEventPublisher.class);

	private final JmsTemplate jmsTemplate;

	public OrderEventPublisher(JmsTemplate jmsTemplate) {
		this.jmsTemplate = jmsTemplate;
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void publish(OrderPlacedEvent event) {
		try {
			jmsTemplate.convertAndSend(OrderEvents.TOPIC, event);
			log.info("Published {} for order {} to topic {} (event {})", OrderEvents.TYPE_ID, event.orderId(),
					OrderEvents.TOPIC, event.eventId());
		} catch (JmsException e) {
			log.error("Order {} was saved but {} could not be published to {}: {}", event.orderId(),
					OrderEvents.TYPE_ID, OrderEvents.TOPIC, e.getMessage());
		}
	}
}
