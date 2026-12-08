package com.certainlyinstock.product_service.config;

import java.util.Map;

import org.springframework.boot.jms.autoconfigure.DefaultJmsListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jms.config.DefaultJmsListenerContainerFactory;
import org.springframework.jms.support.converter.JacksonJsonMessageConverter;
import org.springframework.jms.support.converter.MessageConverter;
import org.springframework.jms.support.converter.MessageType;

import com.certainlyinstock.product_service.messaging.OrderEvents;
import com.certainlyinstock.product_service.messaging.OrderPlacedEvent;
import com.certainlyinstock.product_service.messaging.StockShortageEvent;

import jakarta.jms.ConnectionFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * JMS setup for consuming the orders.placed topic.
 *
 * <ul>
 * <li>Messages are JSON with a logical type in the {@code _type} property: {@code OrderPlaced}
 * (received) maps to {@link OrderPlacedEvent}, {@code StockShortage} (sent) to
 * {@link StockShortageEvent}.</li>
 * <li>The listener uses a <b>shared durable</b> subscription ("inventory"): Artemis keeps
 * messages while product-service is down and delivers them when it comes back. No JMS client id
 * is needed.</li>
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
    DefaultJmsListenerContainerFactory orderEventsListenerFactory(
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
