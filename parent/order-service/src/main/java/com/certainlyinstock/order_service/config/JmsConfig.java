package com.certainlyinstock.order_service.config;

import java.util.Map;

import org.springframework.boot.jms.autoconfigure.DefaultJmsListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jms.config.DefaultJmsListenerContainerFactory;
import org.springframework.jms.support.converter.JacksonJsonMessageConverter;
import org.springframework.jms.support.converter.MessageConverter;
import org.springframework.jms.support.converter.MessageType;

import com.certainlyinstock.order_service.messaging.OrderEvents;
import com.certainlyinstock.order_service.messaging.OrderPlacedEvent;
import com.certainlyinstock.order_service.messaging.StockShortageEvent;

import jakarta.jms.ConnectionFactory;

import tools.jackson.databind.json.JsonMapper;

/**
 * Messages are JSON text with a logical type id ({@code _type=OrderPlaced}) instead of a Java
 * class name, so consumers can map them to their own classes. Boot applies this converter to
 * its auto-configured JmsTemplate. Uses Boot's JsonMapper, so dates and numbers are written the
 * same way as in the REST responses. {@code spring.jms.pub-sub-domain=true} makes destinations
 * topics.
 *
 * <p>Received: {@code StockShortage} from product-service, on a <b>shared durable</b> subscription
 * ("order-service" on orders.stock-shortage), so messages wait in Artemis while this service is
 * down. Boot's configurer makes the session transacted: a listener exception means a redelivery
 * (2 s apart, 5 attempts, then DLQ).
 */
@Configuration
public class JmsConfig {

	public static final String SHORTAGE_LISTENER_FACTORY = "stockShortageListenerFactory";

	@Bean
	MessageConverter jacksonJmsMessageConverter(JsonMapper jsonMapper) {
		JacksonJsonMessageConverter converter = new JacksonJsonMessageConverter(jsonMapper);
		converter.setTargetType(MessageType.TEXT);
		converter.setTypeIdPropertyName(OrderEvents.TYPE_ID_PROPERTY);
		converter.setTypeIdMappings(Map.of(OrderEvents.TYPE_ID, OrderPlacedEvent.class,
				OrderEvents.SHORTAGE_TYPE_ID, StockShortageEvent.class));
		return converter;
	}

	@Bean(SHORTAGE_LISTENER_FACTORY)
	DefaultJmsListenerContainerFactory stockShortageListenerFactory(
			DefaultJmsListenerContainerFactoryConfigurer configurer, ConnectionFactory connectionFactory) {
		DefaultJmsListenerContainerFactory factory = new DefaultJmsListenerContainerFactory();
		// Applies the message converter, transacted sessions and observation (tracing).
		configurer.configure(factory, connectionFactory);
		factory.setPubSubDomain(true);
		factory.setSubscriptionDurable(true);
		factory.setSubscriptionShared(true);
		return factory;
	}
}
