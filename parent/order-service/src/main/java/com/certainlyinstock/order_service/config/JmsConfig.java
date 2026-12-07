package com.certainlyinstock.order_service.config;

import java.util.Map;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jms.support.converter.JacksonJsonMessageConverter;
import org.springframework.jms.support.converter.MessageConverter;
import org.springframework.jms.support.converter.MessageType;

import com.certainlyinstock.order_service.messaging.OrderEvents;
import com.certainlyinstock.order_service.messaging.OrderPlacedEvent;

import tools.jackson.databind.json.JsonMapper;

/**
 * Messages are JSON text with a logical type id ({@code _type=OrderPlaced}) instead of a Java
 * class name, so consumers can map them to their own classes. Boot applies this converter to
 * its auto-configured JmsTemplate. Uses Boot's JsonMapper, so dates and numbers are written the
 * same way as in the REST responses. {@code spring.jms.pub-sub-domain=true} makes destinations
 * topics.
 */
@Configuration
public class JmsConfig {

	@Bean
	MessageConverter jacksonJmsMessageConverter(JsonMapper jsonMapper) {
		JacksonJsonMessageConverter converter = new JacksonJsonMessageConverter(jsonMapper);
		converter.setTargetType(MessageType.TEXT);
		converter.setTypeIdPropertyName(OrderEvents.TYPE_ID_PROPERTY);
		converter.setTypeIdMappings(Map.of(OrderEvents.TYPE_ID, OrderPlacedEvent.class));
		return converter;
	}
}
