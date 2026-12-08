package com.certainlyinstock.order_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.time.Instant;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.certainlyinstock.order_service.entity.CustomerOrder;
import com.certainlyinstock.order_service.entity.Payment;
import com.certainlyinstock.order_service.messaging.OrderEvents;
import com.certainlyinstock.order_service.messaging.OrderPlacedEvent;
import com.certainlyinstock.order_service.repository.CustomerOrderRepository;
import com.certainlyinstock.order_service.repository.OrderRepository;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import jakarta.jms.Connection;
import jakarta.jms.ConnectionFactory;
import jakarta.jms.Message;
import jakarta.jms.MessageConsumer;
import jakarta.jms.Session;
import jakarta.jms.TextMessage;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checkout against a stub that plays both cart-service and product-service. It is registered
 * as both services in the discovery client, so the load-balanced RestClients find it, and it
 * records every call so tests can check what checkout asked for.
 *
 * JMS uses Boot's embedded Artemis broker (artemis-jakarta-server is on the test classpath).
 * Each test subscribes to the orders.placed topic before checking out, so it sees exactly the
 * messages that checkout published.
 */
@SpringBootTest(properties = {
		"eureka.client.enabled=false",
		"spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost:9/jwks" })
@AutoConfigureMockMvc
class CheckoutTests {

	private static final String CHECKOUT = "/api/orders/checkout/1";

	/** Cart JSON returned for user 1. */
	private static volatile String cartJson;
	/** Product JSON by pid; a missing pid returns 404. */
	private static final Map<Integer, String> products = new ConcurrentHashMap<>();
	/** Stock JSON by pid. */
	private static final Map<Integer, String> stock = new ConcurrentHashMap<>();
	/** Status returned for DELETE (clear cart). */
	private static volatile int clearCartStatus;
	private static final List<String> calls = new CopyOnWriteArrayList<>();
	private static final List<String> authHeaders = new CopyOnWriteArrayList<>();
	private static final HttpServer backend = startBackend();

	@Autowired
	private MockMvc mvc;

	@Autowired
	private CustomerOrderRepository orders;

	@Autowired
	private OrderRepository payments;

	@Autowired
	private ConnectionFactory connectionFactory;

	@Autowired
	private JsonMapper jsonMapper;

	private Connection jmsConnection;
	private MessageConsumer orderPlacedConsumer;

	private static HttpServer startBackend() {
		HttpServer server;
		try {
			server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		server.createContext("/", CheckoutTests::handle);
		server.start();
		return server;
	}

	private static void handle(HttpExchange exchange) throws IOException {
		String method = exchange.getRequestMethod();
		String path = exchange.getRequestURI().getPath();
		calls.add(method + " " + path);
		authHeaders.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));

		String productPrefix = "/certainlyinstock/product-service/products/";
		if (method.equals("GET") && path.equals("/users/1/cart")) {
			respond(exchange, 200, cartJson);
		} else if (method.equals("DELETE") && path.equals("/users/1/cart/items")) {
			respond(exchange, clearCartStatus, null);
		} else if (method.equals("GET") && path.startsWith(productPrefix) && path.endsWith("/stock")) {
			int pid = Integer.parseInt(path.substring(productPrefix.length(), path.length() - "/stock".length()));
			respond(exchange, stock.containsKey(pid) ? 200 : 404, stock.get(pid));
		} else if (method.equals("GET") && path.startsWith(productPrefix)) {
			int pid = Integer.parseInt(path.substring(productPrefix.length()));
			respond(exchange, products.containsKey(pid) ? 200 : 404, products.get(pid));
		} else {
			respond(exchange, 404, null);
		}
	}

	private static void respond(HttpExchange exchange, int status, String json) throws IOException {
		byte[] body = json == null ? new byte[0] : json.getBytes(StandardCharsets.UTF_8);
		if (body.length > 0) {
			exchange.getResponseHeaders().add("Content-Type", "application/json");
		}
		exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
		if (body.length > 0) {
			exchange.getResponseBody().write(body);
		}
		exchange.close();
	}

	@DynamicPropertySource
	static void backendInstances(DynamicPropertyRegistry registry) {
		String uri = "http://127.0.0.1:" + backend.getAddress().getPort();
		registry.add("spring.cloud.discovery.client.simple.instances.cart-service[0].uri", () -> uri);
		registry.add("spring.cloud.discovery.client.simple.instances.product-service[0].uri", () -> uri);
	}

	@AfterAll
	static void stopBackend() {
		backend.stop(0);
	}

	@BeforeEach
	void reset() {
		payments.deleteAll();
		orders.deleteAll();
		calls.clear();
		authHeaders.clear();
		products.clear();
		stock.clear();
		clearCartStatus = 204;
		// Two items: 2 x 10.50 and 1 x 4.00 = 25.00
		cartJson = "{\"userId\":1,\"items\":[{\"productId\":5,\"quantity\":2},{\"productId\":9,\"quantity\":1}]}";
		product(5, "Shoes", "10.50", true, 10, false);
		product(9, "Tops", "4.00", true, 3, false);
	}

	@BeforeEach
	void subscribeToOrderPlaced() throws Exception {
		jmsConnection = connectionFactory.createConnection();
		Session session = jmsConnection.createSession(false, Session.AUTO_ACKNOWLEDGE);
		orderPlacedConsumer = session.createConsumer(session.createTopic(OrderEvents.TOPIC));
		jmsConnection.start();
	}

	@AfterEach
	void closeJms() throws Exception {
		jmsConnection.close();
	}

	private static void product(int pid, String category, String price, boolean forSale, int qty, boolean backorder) {
		products.put(pid, "{\"pid\":" + pid + ",\"category\":\"" + category + "\",\"image\":\"x.png\",\"price\":"
				+ price + ",\"status\":" + forSale + ",\"dateAdded\":\"2026-01-01\",\"lastUpdated\":\"2026-01-01\"}");
		stock.put(pid, "{\"pid\":" + pid + ",\"qty\":" + qty + ",\"backorder\":" + backorder + "}");
	}

	private static RequestPostProcessor customer() {
		return jwt().jwt(token -> token.tokenValue("customer-token")
						.claim("preferred_username", "customer@certainlyinstock.local")
						.claim("email", "customer@certainlyinstock.local")
						.claim("name", "Casey Customer"))
				.authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
	}

	private static RequestPostProcessor role(String role) {
		return jwt().authorities(new SimpleGrantedAuthority("ROLE_" + role));
	}

	@Test
	void checkoutPlacesTheOrderRecordsThePaymentAndClearsTheCart() throws Exception {
		String location = mvc.perform(post(CHECKOUT).with(customer())
						.contentType("application/json").content("{\"paymentMethod\":\"PAYPAL\"}"))
				.andExpect(status().isCreated())
				.andExpect(header().exists("Location"))
				.andExpect(jsonPath("$.userId").value(1))
				.andExpect(jsonPath("$.status").value("PLACED"))
				.andExpect(jsonPath("$.customerEmail").value("customer@certainlyinstock.local"))
				.andExpect(jsonPath("$.customerName").value("Casey Customer"))
				.andExpect(jsonPath("$.total").value(25.00))
				.andExpect(jsonPath("$.items.length()").value(2))
				.andExpect(jsonPath("$.items[0].productId").value(5))
				.andExpect(jsonPath("$.items[0].category").value("Shoes"))
				.andExpect(jsonPath("$.items[0].unitPrice").value(10.50))
				.andExpect(jsonPath("$.items[0].lineTotal").value(21.00))
				.andReturn().getResponse().getHeader("Location");

		List<CustomerOrder> saved = orders.findAllByOrderByCreatedAtDesc();
		assertThat(saved).hasSize(1);
		CustomerOrder order = saved.get(0);
		assertThat(location).isEqualTo("/api/orders/" + order.getId());
		assertThat(order.getTotal()).isEqualByComparingTo("25.00");

		List<Payment> paid = payments.findByOrderId(order.getId());
		assertThat(paid).hasSize(1);
		assertThat(paid.get(0).getAmount()).isEqualByComparingTo("25.00");
		assertThat(paid.get(0).getStatus()).isEqualTo("COMPLETED");
		assertThat(paid.get(0).getPaymentMethod()).isEqualTo("PAYPAL");
		assertThat(paid.get(0).getUserId()).isEqualTo(1L);

		assertThat(calls).contains("GET /users/1/cart", "DELETE /users/1/cart/items",
				"GET /certainlyinstock/product-service/products/5",
				"GET /certainlyinstock/product-service/products/5/stock");
		// Every downstream call carried the customer's own token.
		assertThat(authHeaders).isNotEmpty().allMatch("Bearer customer-token"::equals);
	}

	@Test
	void checkoutPublishesOneOrderPlacedMessage() throws Exception {
		mvc.perform(post(CHECKOUT).with(customer())).andExpect(status().isCreated());
		CustomerOrder order = orders.findAllByOrderByCreatedAtDesc().get(0);

		Message message = orderPlacedConsumer.receive(5000);
		assertThat(message).isInstanceOf(TextMessage.class);
		// The type travels as a logical name, not a Java class name.
		assertThat(message.getStringProperty(OrderEvents.TYPE_ID_PROPERTY)).isEqualTo("OrderPlaced");

		String json = ((TextMessage) message).getText();
		OrderPlacedEvent event = jsonMapper.readValue(json, OrderPlacedEvent.class);
		assertThat(event.eventId()).isNotBlank();
		assertThat(event.orderId()).isEqualTo(order.getId());
		assertThat(event.userId()).isEqualTo(1L);
		assertThat(event.customerEmail()).isEqualTo("customer@certainlyinstock.local");
		assertThat(event.customerName()).isEqualTo("Casey Customer");
		assertThat(event.total()).isEqualByComparingTo("25.00");
		assertThat(event.placedAt()).isBeforeOrEqualTo(Instant.now());
		assertThat(event.items()).hasSize(2);
		assertThat(event.items().get(0).productId()).isEqualTo(5L);
		assertThat(event.items().get(0).category()).isEqualTo("Shoes");
		assertThat(event.items().get(0).quantity()).isEqualTo(2);
		assertThat(event.items().get(0).unitPrice()).isEqualByComparingTo("10.50");

		assertThat(orderPlacedConsumer.receive(500)).as("exactly one message").isNull();
	}

	@Test
	void eachOrderGetsItsOwnEventId() throws Exception {
		mvc.perform(post(CHECKOUT).with(customer())).andExpect(status().isCreated());
		mvc.perform(post(CHECKOUT).with(customer())).andExpect(status().isCreated());

		String first = ((TextMessage) orderPlacedConsumer.receive(5000)).getText();
		String second = ((TextMessage) orderPlacedConsumer.receive(5000)).getText();
		assertThat(jsonMapper.readValue(first, OrderPlacedEvent.class).eventId())
				.isNotEqualTo(jsonMapper.readValue(second, OrderPlacedEvent.class).eventId());
	}

	@Test
	void paymentMethodDefaultsToCardWithoutABody() throws Exception {
		mvc.perform(post(CHECKOUT).with(customer())).andExpect(status().isCreated());

		assertThat(payments.findAll()).singleElement()
				.satisfies(payment -> assertThat(payment.getPaymentMethod()).isEqualTo("CARD"));
	}

	@Test
	void emptyCartIsRejectedWith400() throws Exception {
		cartJson = "{\"userId\":1,\"items\":[]}";

		mvc.perform(post(CHECKOUT).with(customer()))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.title").value("Checkout rejected"));

		assertNothingSaved();
	}

	@Test
	void notEnoughStockIsRejectedWith409ListingEachProblem() throws Exception {
		product(9, "Tops", "4.00", true, 0, false);
		cartJson = "{\"userId\":1,\"items\":[{\"productId\":5,\"quantity\":11},{\"productId\":9,\"quantity\":1}]}";

		mvc.perform(post(CHECKOUT).with(customer()))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.problems.length()").value(2))
				.andExpect(jsonPath("$.problems[0]").value("Product 5: requested 11, only 10 in stock"))
				.andExpect(jsonPath("$.problems[1]").value("Product 9: requested 1, only 0 in stock"));

		assertNothingSaved();
	}

	@Test
	void backorderDoesNotAllowOrderingBeyondStock() throws Exception {
		product(9, "Tops", "4.00", true, 0, true);

		mvc.perform(post(CHECKOUT).with(customer()))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.problems[0]").value("Product 9: requested 1, only 0 in stock"));

		assertNothingSaved();
	}

	@Test
	void productsNotForSaleOrDeletedAreRejected() throws Exception {
		product(5, "Shoes", "10.50", false, 10, false);
		products.remove(9);
		stock.remove(9);

		mvc.perform(post(CHECKOUT).with(customer()))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.problems[0]").value("Product 5 is not for sale"))
				.andExpect(jsonPath("$.problems[1]").value("Product 9 no longer exists"));

		assertNothingSaved();
	}

	@Test
	void orderStandsEvenIfTheCartCannotBeCleared() throws Exception {
		clearCartStatus = 500;

		mvc.perform(post(CHECKOUT).with(customer())).andExpect(status().isCreated());

		assertThat(orders.count()).isEqualTo(1);
		assertThat(payments.count()).isEqualTo(1);
	}

	@Test
	void ordersCanBeReadBackByIdAndByUser() throws Exception {
		mvc.perform(post(CHECKOUT).with(customer())).andExpect(status().isCreated());
		Long id = orders.findAllByOrderByCreatedAtDesc().get(0).getId();

		mvc.perform(get("/api/orders/" + id).with(customer()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.id").value(id))
				.andExpect(jsonPath("$.items.length()").value(2));
		mvc.perform(get("/api/orders/user/1").with(customer()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(1));
		mvc.perform(get("/api/orders/user/2").with(customer()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(0));
		mvc.perform(get("/api/orders/999999").with(customer())).andExpect(status().isNotFound());
	}

	@Test
	void customerCannotReadAnotherCustomersOrders() throws Exception {
		mvc.perform(post(CHECKOUT).with(customer())).andExpect(status().isCreated());
		Long id = orders.findAllByOrderByCreatedAtDesc().get(0).getId();
		RequestPostProcessor someoneElse = jwt().jwt(token -> token.claim("email", "someone.else@example.com"))
				.authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));

		// Reported as not found, so the order's existence isn't revealed either.
		mvc.perform(get("/api/orders/" + id).with(someoneElse)).andExpect(status().isNotFound());
		mvc.perform(get("/api/orders/user/1").with(someoneElse))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(0));
		// A token without an email claim owns nothing.
		mvc.perform(get("/api/orders/" + id).with(role("CUSTOMER"))).andExpect(status().isNotFound());

		// An admin sees every order.
		mvc.perform(get("/api/orders/" + id).with(role("ADMIN"))).andExpect(status().isOk());
		mvc.perform(get("/api/orders/user/1").with(role("ADMIN")))
				.andExpect(jsonPath("$.length()").value(1));
	}

	@Test
	void onlyAdminsListAllOrders() throws Exception {
		mvc.perform(get("/api/orders").with(role("CUSTOMER"))).andExpect(status().isForbidden());
		mvc.perform(get("/api/orders").with(role("ADMIN"))).andExpect(status().isOk());
	}

	@Test
	void checkoutRequiresAToken() throws Exception {
		mvc.perform(post(CHECKOUT)).andExpect(status().isUnauthorized());

		assertThat(calls).isEmpty();
	}

	private void assertNothingSaved() {
		assertThat(orders.count()).isZero();
		assertThat(payments.count()).isZero();
		assertThat(calls).doesNotContain("DELETE /users/1/cart/items");
		try {
			assertThat(orderPlacedConsumer.receive(500)).as("no OrderPlaced message").isNull();
		} catch (jakarta.jms.JMSException e) {
			throw new IllegalStateException(e);
		}
	}
}
