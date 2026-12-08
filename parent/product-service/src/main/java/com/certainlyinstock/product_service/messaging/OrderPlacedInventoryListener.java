package com.certainlyinstock.product_service.messaging;

import java.time.Instant;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jms.annotation.JmsListener;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.stereotype.Component;

import com.certainlyinstock.product_service.config.JmsConfig;
import com.certainlyinstock.product_service.service.StockDecrementService;

/**
 * Lowers stock for every OrderPlaced message (subscription "inventory" on orders.placed). If an
 * order asked for more than the stock held, publishes a StockShortage message so order-service
 * can mark the order UNFULFILLED.
 *
 * The StockShortage send uses the listener's transacted JMS session, so it is committed together
 * with the acknowledgement of the OrderPlaced message. If that commit fails, the OrderPlaced message
 * is redelivered; the stock is not lowered again, but the StockShortage message is sent again
 * (order-service ignores an order it has already marked).
 */
@Component
public class OrderPlacedInventoryListener {

    private static final Logger log = LoggerFactory.getLogger(OrderPlacedInventoryListener.class);

    private final StockDecrementService stockDecrementService;
    private final JmsTemplate jmsTemplate;

    public OrderPlacedInventoryListener(StockDecrementService stockDecrementService, JmsTemplate jmsTemplate) {
        this.stockDecrementService = stockDecrementService;
        this.jmsTemplate = jmsTemplate;
    }

    @JmsListener(destination = OrderEvents.TOPIC, subscription = OrderEvents.SUBSCRIPTION,
            containerFactory = JmsConfig.ORDER_EVENTS_LISTENER_FACTORY)
    public void onOrderPlaced(OrderPlacedEvent event) {
        log.info("Received OrderPlaced for order {} (event {})", event.orderId(), event.eventId());
        StockDecrementService.Result result = stockDecrementService.apply(event);
        if (result.hasShortages()) {
            StockShortageEvent shortage = new StockShortageEvent(UUID.randomUUID().toString(), event.orderId(),
                    event.eventId(), event.customerEmail(), event.customerName(), result.shortages(), Instant.now());
            jmsTemplate.convertAndSend(OrderEvents.SHORTAGE_TOPIC, shortage);
            log.warn("Order {} cannot be fulfilled; published StockShortage {}", event.orderId(),
                    result.shortages());
        }
    }
}
