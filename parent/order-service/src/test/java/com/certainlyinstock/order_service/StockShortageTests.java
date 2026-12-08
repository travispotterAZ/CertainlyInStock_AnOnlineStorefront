package com.certainlyinstock.order_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.certainlyinstock.order_service.entity.CustomerOrder;
import com.certainlyinstock.order_service.entity.OrderItem;
import com.certainlyinstock.order_service.entity.Payment;
import com.certainlyinstock.order_service.messaging.OrderEvents;
import com.certainlyinstock.order_service.messaging.StockShortageEvent;
import com.certainlyinstock.order_service.messaging.StockShortageEvent.Shortage;
import com.certainlyinstock.order_service.repository.CustomerOrderRepository;
import com.certainlyinstock.order_service.repository.OrderRepository;

/**
 * product-service's StockShortage message, published through the embedded Artemis broker, marks
 * the order UNFULFILLED.
 */
@SpringBootTest(properties = {
		"eureka.client.enabled=false",
		"spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost:9/jwks" })
@AutoConfigureMockMvc
class StockShortageTests {

	private static final Duration TIMEOUT = Duration.ofSeconds(15);

	@Autowired
	private JmsTemplate jmsTemplate;

	@Autowired
	private CustomerOrderRepository orders;

	@Autowired
	private OrderRepository payments;

	@Autowired
	private MockMvc mvc;

	private CustomerOrder placedOrder() {
		CustomerOrder order = new CustomerOrder(1L, "casey@example.com", "Casey");
		order.addItem(new OrderItem(4L, "tops", 3, new BigDecimal("22.00")));
		order.addItem(new OrderItem(6L, "shoes", 1, new BigDecimal("150.25")));
		CustomerOrder saved = orders.save(order);
		payments.save(new Payment(saved.getId(), 1L, saved.getTotal(), "CARD", "COMPLETED"));
		return saved;
	}

	/** The customer who placed {@link #placedOrder()}: orders are only shown to their owner. */
	private static RequestPostProcessor owner() {
		return jwt().jwt(token -> token.claim("email", "casey@example.com"))
				.authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
	}

	private String paymentStatus(long orderId) {
		return payments.findByOrderId(orderId).getFirst().getStatus();
	}

	private static StockShortageEvent shortage(long orderId, Shortage... shortages) {
		return new StockShortageEvent(UUID.randomUUID().toString(), orderId, UUID.randomUUID().toString(),
				"casey@example.com", "Casey", List.of(shortages), Instant.now());
	}

	private String orderStatus(long orderId) {
		return orders.findById(orderId).orElseThrow().getStatus();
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
	void stockShortageMarksTheOrderUnfulfilled() throws Exception {
		long id = placedOrder().getId();

		jmsTemplate.convertAndSend(OrderEvents.SHORTAGE_TOPIC, shortage(id, new Shortage(4L, 3, 1)));
		await(() -> CustomerOrder.STATUS_UNFULFILLED.equals(orderStatus(id)), "order " + id + " to be UNFULFILLED");

		mvc.perform(get("/api/orders/" + id).with(owner()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("UNFULFILLED"))
				.andExpect(jsonPath("$.statusReason").value("Not enough stock: product 4 (ordered 3, available 1)"));
		assertThat(paymentStatus(id)).isEqualTo("REFUNDED");
	}

	@Test
	void repeatedShortageKeepsTheFirstReason() {
		long id = placedOrder().getId();
		long marker = placedOrder().getId();

		jmsTemplate.convertAndSend(OrderEvents.SHORTAGE_TOPIC, shortage(id, new Shortage(4L, 3, 1)));
		jmsTemplate.convertAndSend(OrderEvents.SHORTAGE_TOPIC,
				shortage(id, new Shortage(4L, 3, 1), new Shortage(6L, 1, 0)));
		// One listener thread handles messages in order, so once the marker is done both
		// messages for the first order have been handled.
		jmsTemplate.convertAndSend(OrderEvents.SHORTAGE_TOPIC, shortage(marker, new Shortage(6L, 1, 0)));
		await(() -> CustomerOrder.STATUS_UNFULFILLED.equals(orderStatus(marker)), "marker order to be UNFULFILLED");

		assertThat(orders.findById(id).orElseThrow().getStatusReason())
				.isEqualTo("Not enough stock: product 4 (ordered 3, available 1)");
	}

	@Test
	void shortageForAnUnknownOrderIsIgnored() {
		long marker = placedOrder().getId();

		jmsTemplate.convertAndSend(OrderEvents.SHORTAGE_TOPIC, shortage(999_999L, new Shortage(4L, 1, 0)));
		jmsTemplate.convertAndSend(OrderEvents.SHORTAGE_TOPIC, shortage(marker, new Shortage(4L, 1, 0)));

		// The unknown order did not block the listener or end up redelivered in a loop.
		await(() -> CustomerOrder.STATUS_UNFULFILLED.equals(orderStatus(marker)), "marker order to be UNFULFILLED");
	}

	@Test
	void newOrderHasNoStatusReason() throws Exception {
		long id = placedOrder().getId();

		mvc.perform(get("/api/orders/" + id).with(owner()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("PLACED"))
				.andExpect(jsonPath("$.statusReason").doesNotExist());
		assertThat(paymentStatus(id)).isEqualTo("COMPLETED");
	}
}
