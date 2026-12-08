package com.certainlyinstock.notification_service.config;

import java.util.Map;

import org.springframework.boot.jms.autoconfigure.DefaultJmsListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jms.config.DefaultJmsListenerContainerFactory;
import org.springframework.jms.support.converter.JacksonJsonMessageConverter;
import org.springframework.jms.support.converter.MessageConverter;
import org.springframework.jms.support.converter.MessageType;

import com.certainlyinstock.notification_service.messaging.OrderEvents;
import com.certainlyinstock.notification_service.messaging.OrderPlacedEvent;
import com.certainlyinstock.notification_service.messaging.StockShortageEvent;

import jakarta.jms.ConnectionFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * JMS setup for consuming the orders.placed and orders.stock-shortage topics.
 *
 * <ul>
 * <li>Messages are JSON; the {@code _type} property maps {@code OrderPlaced} and
 * {@code StockShortage} to this service's own {@link OrderPlacedEvent} and
 * {@link StockShortageEvent}.</li>
 * <li>The listeners use <b>shared durable</b> subscriptions: Artemis keeps messages for
 * "notification-service" (and "notification-service.shortage") while the service is down and delivers them when it comes back. Shared
 * means no JMS client id is needed, and several instances could split the work.</li>
 * <li>Boot's configurer makes the session transacted: if handling a message throws, it is rolled
 * back and Artemis redelivers it (2 s apart, 5 attempts, then DLQ; see artemis/broker.properties).</li>
 * </ul>
 */
@Configuration
public class JmsConfig {

	public static final String ORDER_EVENTS_LISTENER_FACTORY = "orderEventsListenerFactory";

	@Bean
	MessageConverter jacksonJmsMessageConverter(JsonMapper jsonMapper) {
		JacksonJsonMessageConverter converter = new JacksonJsonMessageConverter(jsonMapper);
		converter.setTargetType(MessageType.TEXT);
		converter.setTypeIdPropertyName(OrderEvents.TYPE_ID_PROPERTY);
		converter.setTypeIdMappings(Map.of(OrderEvents.TYPE_ID, OrderPlacedEvent.class,
				OrderEvents.SHORTAGE_TYPE_ID, StockShortageEvent.class));
		return converter;
	}

	@Bean(ORDER_EVENTS_LISTENER_FACTORY)
	DefaultJmsListenerContainerFactory orderEventsListenerFactory(DefaultJmsListenerContainerFactoryConfigurer configurer,
			ConnectionFactory connectionFactory) {
		DefaultJmsListenerContainerFactory factory = new DefaultJmsListenerContainerFactory();
		// Applies the message converter, transacted sessions and observation (tracing).
		configurer.configure(factory, connectionFactory);
		factory.setPubSubDomain(true);
		factory.setSubscriptionDurable(true);
		factory.setSubscriptionShared(true);
		return factory;
	}
}
