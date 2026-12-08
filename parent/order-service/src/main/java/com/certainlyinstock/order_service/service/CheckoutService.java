package com.certainlyinstock.order_service.service;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import com.certainlyinstock.order_service.client.CartClient;
import com.certainlyinstock.order_service.client.ProductClient;
import com.certainlyinstock.order_service.dto.CartView;
import com.certainlyinstock.order_service.dto.CheckoutRequest;
import com.certainlyinstock.order_service.dto.OrderResponse;
import com.certainlyinstock.order_service.dto.ProductView;
import com.certainlyinstock.order_service.dto.StockView;
import com.certainlyinstock.order_service.entity.CustomerOrder;
import com.certainlyinstock.order_service.entity.OrderItem;
import com.certainlyinstock.order_service.entity.Payment;
import com.certainlyinstock.order_service.exception.CheckoutRejectedException;
import com.certainlyinstock.order_service.messaging.OrderPlacedEvent;
import com.certainlyinstock.order_service.repository.CustomerOrderRepository;
import com.certainlyinstock.order_service.repository.OrderRepository;

/**
 * Turns a user's cart into an order.
 *
 * <ol>
 * <li>Read the cart from cart-service (empty: 400).</li>
 * <li>Read each product's price and stock from product-service. Not enough stock, not for
 * sale, or deleted: 409 listing every problem; nothing is saved. The {@code backorder} flag is
 * ignored: product-service never lets stock go below 0, so an order larger than the stock could
 * never be fulfilled.</li>
 * <li>Save the order and its payment in one database transaction, and raise
 * {@link OrderPlacedEvent}. It is published to the JMS topic only after that transaction
 * commits (OrderEventPublisher).</li>
 * <li>Clear the cart. If that fails the order still stands (it is already saved and paid),
 * so the failure is only logged.</li>
 * </ol>
 *
 * The HTTP calls are made outside the transaction so no database connection is held while
 * waiting on other services. Stock is only checked here; it is decremented asynchronously
 * when product-service receives the OrderPlaced message (Phase 6), so two simultaneous
 * checkouts of the last unit can both succeed.
 */
@Service
public class CheckoutService {

	private static final Logger log = LoggerFactory.getLogger(CheckoutService.class);
	private static final String PAYMENT_COMPLETED = "COMPLETED";

	private final CartClient cartClient;
	private final ProductClient productClient;
	private final CustomerOrderRepository orderRepository;
	private final OrderRepository paymentRepository;
	private final TransactionTemplate transactionTemplate;
	private final ApplicationEventPublisher eventPublisher;

	public CheckoutService(CartClient cartClient, ProductClient productClient,
			CustomerOrderRepository orderRepository, OrderRepository paymentRepository,
			PlatformTransactionManager transactionManager, ApplicationEventPublisher eventPublisher) {
		this.cartClient = cartClient;
		this.productClient = productClient;
		this.orderRepository = orderRepository;
		this.paymentRepository = paymentRepository;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.eventPublisher = eventPublisher;
	}

	public OrderResponse checkout(Long userId, Jwt jwt, CheckoutRequest request) {
		CartView cart = cartClient.getCart(userId);
		if (cart == null || cart.items() == null || cart.items().isEmpty()) {
			throw CheckoutRejectedException.emptyCart(userId);
		}

		CustomerOrder order = new CustomerOrder(userId, jwt.getClaimAsString("email"), customerName(jwt));
		List<String> problems = new ArrayList<>();
		for (CartView.Line line : cart.items()) {
			addLine(order, line, problems);
		}
		if (!problems.isEmpty()) {
			throw CheckoutRejectedException.unavailable(problems);
		}
		if (order.getCustomerEmail() == null) {
			log.warn("Token of user {} has no email claim; order confirmation cannot be emailed", userId);
		}

		String paymentMethod = (request == null ? new CheckoutRequest(null) : request).paymentMethodOrDefault();
		CustomerOrder saved = transactionTemplate.execute(status -> {
			CustomerOrder persisted = orderRepository.save(order);
			paymentRepository.save(new Payment(persisted.getId(), userId, persisted.getTotal(), paymentMethod,
					PAYMENT_COMPLETED));
			// Delivered to OrderEventPublisher only once this transaction commits.
			eventPublisher.publishEvent(OrderPlacedEvent.from(persisted));
			return persisted;
		});
		log.info("Order {} placed for user {}: {} item(s), total {}", saved.getId(), userId,
				saved.getItems().size(), saved.getTotal());

		try {
			cartClient.clearCart(userId);
		} catch (RestClientException e) {
			log.warn("Order {} was placed but the cart of user {} could not be cleared: {}", saved.getId(),
					userId, e.getMessage());
		}
		return OrderResponse.from(saved);
	}

	@Transactional(readOnly = true)
	/**
	 * @param callerEmail if not null (a customer, not an admin), the order must have been placed
	 *        with this email; someone else's order is reported as not found, so its existence
	 *        isn't revealed
	 */
	public OrderResponse getOrder(Long id, String callerEmail) {
		return orderRepository.findById(id)
				.filter(order -> isOwnedBy(order, callerEmail))
				.map(OrderResponse::from)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));
	}

	@Transactional(readOnly = true)
	/** @param callerEmail as for {@link #getOrder}: a customer only gets the orders they placed */
	public List<OrderResponse> getOrdersForUser(Long userId, String callerEmail) {
		return orderRepository.findByUserIdOrderByCreatedAtDesc(userId).stream()
				.filter(order -> isOwnedBy(order, callerEmail))
				.map(OrderResponse::from).toList();
	}

	private static boolean isOwnedBy(CustomerOrder order, String callerEmail) {
		return callerEmail == null || callerEmail.equalsIgnoreCase(order.getCustomerEmail());
	}

	@Transactional(readOnly = true)
	public List<OrderResponse> getAllOrders() {
		return orderRepository.findAllByOrderByCreatedAtDesc().stream().map(OrderResponse::from).toList();
	}

	private void addLine(CustomerOrder order, CartView.Line line, List<String> problems) {
		Long productId = line.productId();
		Integer quantity = line.quantity();
		if (productId == null || quantity == null || quantity <= 0) {
			problems.add("Cart line for product " + productId + " has an invalid quantity: " + quantity);
			return;
		}

		ProductView product;
		StockView stock;
		try {
			product = productClient.getProduct(productId);
			stock = productClient.getStock(productId);
		} catch (HttpClientErrorException.NotFound e) {
			problems.add("Product " + productId + " no longer exists");
			return;
		}

		if (!Boolean.TRUE.equals(product.status())) {
			problems.add("Product " + productId + " is not for sale");
			return;
		}
		if (product.price() == null) {
			problems.add("Product " + productId + " has no price");
			return;
		}
		int available = stock.qty() == null ? 0 : stock.qty();
		// Backorder does not allow more: such an order would only become UNFULFILLED later.
		if (available < quantity) {
			problems.add("Product " + productId + ": requested " + quantity + ", only " + available + " in stock");
			return;
		}
		order.addItem(new OrderItem(productId, product.category(), quantity, product.price()));
	}

	/** Keycloak puts the full name in "name"; fall back to given_name + family_name. */
	private static String customerName(Jwt jwt) {
		String name = jwt.getClaimAsString("name");
		if (name != null && !name.isBlank()) {
			return name;
		}
		String given = jwt.getClaimAsString("given_name");
		String family = jwt.getClaimAsString("family_name");
		String joined = ((given == null ? "" : given) + " " + (family == null ? "" : family)).trim();
		return joined.isEmpty() ? null : joined;
	}
}
