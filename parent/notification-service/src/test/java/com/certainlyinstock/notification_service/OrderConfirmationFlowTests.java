package com.certainlyinstock.notification_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.certainlyinstock.notification_service.entity.Notification;
import com.certainlyinstock.notification_service.messaging.OrderEvents;
import com.certainlyinstock.notification_service.messaging.OrderPlacedEvent;
import com.certainlyinstock.notification_service.repository.NotificationRepository;

import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

/**
 * End to end through the embedded Artemis broker: each test publishes OrderPlaced to the
 * orders.placed topic, exactly as order-service does, and waits for the listener to record the
 * outcome. The SMTP side is a mock JavaMailSender so the emails can be inspected.
 */
@SpringBootTest(properties = {
		"eureka.client.enabled=false",
		"spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost:9/jwks",
		// JavaMailSender is a mock, which the mail health check cannot use.
		"management.health.mail.enabled=false" })
class OrderConfirmationFlowTests {

	private static final Duration TIMEOUT = Duration.ofSeconds(15);

	@Autowired
	private JmsTemplate jmsTemplate;

	@Autowired
	private NotificationRepository notifications;

	@MockitoBean
	private JavaMailSender mailSender;

	@BeforeEach
	void setUp() {
		notifications.deleteAll();
		// MimeMessageHelper needs a real message to fill in.
		when(mailSender.createMimeMessage()).thenAnswer(inv -> new MimeMessage((Session) null));
	}

	private static OrderPlacedEvent order(long orderId, String email) {
		return new OrderPlacedEvent(UUID.randomUUID().toString(), orderId, 1L, email, "Casey Customer",
				List.of(new OrderPlacedEvent.Item(4L, "Shoes", 2, new BigDecimal("10.50")),
						new OrderPlacedEvent.Item(6L, "Hats", 1, new BigDecimal("1234.00"))),
				new BigDecimal("1255.00"), Instant.parse("2026-12-07T18:30:00Z"));
	}

	private void publish(OrderPlacedEvent event) {
		jmsTemplate.convertAndSend(OrderEvents.TOPIC, event);
	}

	private Notification awaitStatus(long orderId, Notification.Status status) {
		return await(() -> notifications.findByOrderId(orderId)
				.filter(n -> n.getStatus() == status).orElse(null),
				"order " + orderId + " to be " + status);
	}

	private static <T> T await(Supplier<T> probe, String what) {
		Instant deadline = Instant.now().plus(TIMEOUT);
		while (Instant.now().isBefore(deadline)) {
			T value = probe.get();
			if (value != null) {
				return value;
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

	private List<MimeMessage> sentMessages() {
		ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
		if (mockingDetails(mailSender).getInvocations().stream()
				.noneMatch(i -> i.getMethod().getName().equals("send"))) {
			return List.of();
		}
		verify(mailSender, atLeastOnce()).send(captor.capture());
		return captor.getAllValues();
	}

	@Test
	void orderPlacedSendsAnHtmlConfirmation() throws Exception {
		publish(order(101, "casey@example.com"));

		Notification n = awaitStatus(101, Notification.Status.SENT);
		assertThat(n.getRecipient()).isEqualTo("casey@example.com");
		assertThat(n.getAttempts()).isEqualTo(1);
		assertThat(n.getSentAt()).isNotNull();

		List<MimeMessage> sent = sentMessages();
		assertThat(sent).hasSize(1);
		MimeMessage mail = sent.getFirst();
		// The real JavaMailSenderImpl does this on send; it writes the Content-Type header.
		mail.saveChanges();
		assertThat(mail.getRecipients(Message.RecipientType.TO)[0].toString()).isEqualTo("casey@example.com");
		assertThat(mail.getFrom()[0].toString()).isEqualTo("no-reply@certainlyinstock.local");
		assertThat(mail.getSubject()).isEqualTo("Your CertainlyInStock order #101 is confirmed");
		assertThat(mail.getContentType()).startsWith("text/html");
		String html = (String) mail.getContent();
		assertThat(html).contains("Casey Customer", "#101", "2026-12-07 18:30 UTC",
				"Shoes (product 4)", "$10.50", "$21.00", "$1,234.00", "$1,255.00");
	}

	@Test
	void duplicateMessageSendsOnlyOneEmail() throws Exception {
		OrderPlacedEvent event = order(102, "dup@example.com");
		publish(event);
		awaitStatus(102, Notification.Status.SENT);

		publish(event);
		// One listener thread handles messages in order, so once this marker is done the
		// duplicate has been handled too.
		publish(order(103, "marker@example.com"));
		awaitStatus(103, Notification.Status.SENT);

		List<String> recipients = sentMessages().stream().map(m -> {
			try {
				return m.getRecipients(Message.RecipientType.TO)[0].toString();
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		}).toList();
		assertThat(recipients).containsExactly("dup@example.com", "marker@example.com");
		assertThat(notifications.findByOrderId(102L)).get()
				.extracting(Notification::getAttempts).isEqualTo(1);
	}

	@Test
	void failedSendIsRedeliveredAndRetried() {
		doThrow(new MailSendException("SMTP server unavailable"))
				.doNothing()
				.when(mailSender).send(any(MimeMessage.class));

		publish(order(104, "retry@example.com"));

		Notification n = awaitStatus(104, Notification.Status.SENT);
		assertThat(n.getAttempts()).isEqualTo(2);
		assertThat(n.getLastError()).isNull();
		assertThat(sentMessages()).hasSize(2);
	}

	@Test
	void orderWithoutEmailIsSkipped() {
		doNothing().when(mailSender).send(any(MimeMessage.class));

		publish(order(105, null));

		Notification n = awaitStatus(105, Notification.Status.SKIPPED);
		assertThat(n.getAttempts()).isZero();
		assertThat(n.getLastError()).isEqualTo("Order has no customer email address");
		assertThat(sentMessages()).isEmpty();
	}
}
