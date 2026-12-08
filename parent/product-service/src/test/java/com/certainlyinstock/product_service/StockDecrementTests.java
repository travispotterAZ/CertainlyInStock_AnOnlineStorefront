package com.certainlyinstock.product_service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.jms.support.converter.MessageConverter;
import org.springframework.test.context.ActiveProfiles;

import com.certainlyinstock.product_service.messaging.OrderEvents;
import com.certainlyinstock.product_service.messaging.OrderPlacedEvent;
import com.certainlyinstock.product_service.messaging.StockShortageEvent;
import com.certainlyinstock.product_service.messaging.StockShortageEvent.Shortage;

import jakarta.jms.Connection;
import jakarta.jms.ConnectionFactory;
import jakarta.jms.JMSException;
import jakarta.jms.Message;
import jakarta.jms.MessageConsumer;
import jakarta.jms.Session;

/**
 * End to end through the embedded Artemis broker: each test publishes OrderPlaced to the
 * orders.placed topic, exactly as order-service does, and waits for the "inventory" listener to
 * record the event. Each test also subscribes to orders.stock-shortage, so it sees exactly the
 * StockShortage messages its orders caused.
 */
@SpringBootTest
@ActiveProfiles("test")
class StockDecrementTests {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    @Autowired
    private JmsTemplate jmsTemplate;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ConnectionFactory connectionFactory;

    @Autowired
    private MessageConverter messageConverter;

    private Connection connection;
    private MessageConsumer shortageConsumer;

    @BeforeEach
    void setUp() throws JMSException {
        jdbc.update("DELETE FROM processed_order_event");
        jdbc.update("DELETE FROM inventory");
        jdbc.update("DELETE FROM product");

        connection = connectionFactory.createConnection();
        Session session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
        shortageConsumer = session.createConsumer(session.createTopic(OrderEvents.SHORTAGE_TOPIC));
        connection.start();
    }

    @AfterEach
    void closeConnection() throws JMSException {
        connection.close();
    }

    private void product(int pid, int qty, boolean backorder) {
        jdbc.update("INSERT INTO product (pid, category, price, status) VALUES (?, 'tops', 10, TRUE)", pid);
        jdbc.update("INSERT INTO inventory (pid, qty, backorder) VALUES (?, ?, ?)", pid, qty, backorder);
    }

    private int qty(int pid) {
        return jdbc.queryForObject("SELECT qty FROM inventory WHERE pid = ?", Integer.class, pid);
    }

    private static OrderPlacedEvent.Item item(long pid, int quantity) {
        return new OrderPlacedEvent.Item(pid, "tops", quantity, new BigDecimal("10.00"));
    }

    private static OrderPlacedEvent order(long orderId, OrderPlacedEvent.Item... items) {
        return new OrderPlacedEvent(UUID.randomUUID().toString(), orderId, 1L, "casey@example.com", "Casey",
                List.of(items), BigDecimal.TEN, Instant.now());
    }

    /** Publishes the event and waits until the listener has recorded it. */
    private void publishAndAwait(OrderPlacedEvent event) {
        jmsTemplate.convertAndSend(OrderEvents.TOPIC, event);
        await(() -> jdbc.queryForObject("SELECT COUNT(*) FROM processed_order_event WHERE event_id = ?",
                Integer.class, event.eventId()) == 1, "event " + event.eventId() + " to be applied");
    }

    private StockShortageEvent receiveShortage(long timeoutMillis) throws JMSException {
        Message message = shortageConsumer.receive(timeoutMillis);
        if (message == null) {
            return null;
        }
        assertThat(message.getStringProperty(OrderEvents.TYPE_ID_PROPERTY)).isEqualTo(OrderEvents.SHORTAGE_TYPE_ID);
        return (StockShortageEvent) messageConverter.fromMessage(message);
    }

    private StockShortageEvent expectShortage() throws JMSException {
        StockShortageEvent shortage = receiveShortage(TIMEOUT.toMillis());
        assertThat(shortage).as("StockShortage message").isNotNull();
        return shortage;
    }

    private static void await(BooleanSupplier condition, String what) {
        Instant deadline = Instant.now().plus(TIMEOUT);
        while (Instant.now().isBefore(deadline)) {
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("Timed out waiting for " + what);
    }

    @Test
    void orderPlacedLowersStockForEveryItem() throws JMSException {
        product(4, 10, false);
        product(6, 5, false);

        publishAndAwait(order(1, item(4, 2), item(6, 1)));

        assertThat(qty(4)).isEqualTo(8);
        assertThat(qty(6)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT order_id FROM processed_order_event", Long.class)).isEqualTo(1L);
        assertThat(receiveShortage(500)).as("no StockShortage when stock covers the order").isNull();
    }

    @Test
    void redeliveredEventLowersStockOnlyOnce() {
        product(4, 10, false);
        OrderPlacedEvent event = order(2, item(4, 3));

        publishAndAwait(event);
        jmsTemplate.convertAndSend(OrderEvents.TOPIC, event);
        // One listener thread handles messages in order, so once this marker is applied the
        // duplicate has been handled too.
        publishAndAwait(order(3, item(4, 1)));

        assertThat(qty(4)).isEqualTo(6);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processed_order_event", Integer.class)).isEqualTo(2);
    }

    @Test
    void shortOrderChangesNoStockAndReportsTheShortage() throws JMSException {
        product(4, 1, false);
        product(6, 5, false);
        OrderPlacedEvent event = order(4, item(4, 3), item(6, 2));

        publishAndAwait(event);

        // All or nothing: the order is refunded, so product 6 keeps its stock too.
        assertThat(qty(4)).isEqualTo(1);
        assertThat(qty(6)).isEqualTo(5);
        StockShortageEvent shortage = expectShortage();
        assertThat(shortage.orderId()).isEqualTo(4L);
        assertThat(shortage.orderEventId()).isEqualTo(event.eventId());
        assertThat(shortage.eventId()).isNotBlank();
        assertThat(shortage.customerEmail()).isEqualTo("casey@example.com");
        assertThat(shortage.customerName()).isEqualTo("Casey");
        assertThat(shortage.shortages()).containsExactly(new Shortage(4L, 3, 1));
    }

    @Test
    void backorderDoesNotAllowGoingBelowZero() throws JMSException {
        product(4, 1, true);

        publishAndAwait(order(5, item(4, 3)));

        assertThat(qty(4)).isEqualTo(1);
        assertThat(expectShortage().shortages()).containsExactly(new Shortage(4L, 3, 1));
    }

    @Test
    void productWithoutInventoryIsReportedAndNothingIsTaken() throws JMSException {
        product(4, 10, false);

        publishAndAwait(order(6, item(99, 1), item(4, 2)));

        assertThat(qty(4)).isEqualTo(10);
        assertThat(expectShortage().shortages()).containsExactly(new Shortage(99L, 1, 0));
    }

    @Test
    void sameProductOnTwoLinesIsCheckedAsOneQuantity() throws JMSException {
        product(4, 3, false);

        publishAndAwait(order(8, item(4, 2), item(4, 2)));

        assertThat(qty(4)).isEqualTo(3);
        assertThat(expectShortage().shortages()).containsExactly(new Shortage(4L, 4, 3));
    }

    @Test
    void redeliveredShortOrderReportsTheShortageAgainWithoutLoweringStock() throws JMSException {
        product(4, 1, false);
        OrderPlacedEvent event = order(7, item(4, 3));

        publishAndAwait(event);
        assertThat(expectShortage().orderId()).isEqualTo(7L);

        // The StockShortage send might not have been committed the first time, so a redelivery
        // sends it again from the recorded shortages.
        jmsTemplate.convertAndSend(OrderEvents.TOPIC, event);
        StockShortageEvent again = expectShortage();
        assertThat(again.orderId()).isEqualTo(7L);
        assertThat(again.shortages()).containsExactly(new Shortage(4L, 3, 1));
        assertThat(qty(4)).isEqualTo(1);
    }
}
