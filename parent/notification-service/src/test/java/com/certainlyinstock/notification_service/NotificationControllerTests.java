package com.certainlyinstock.notification_service;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.certainlyinstock.notification_service.entity.Notification;
import com.certainlyinstock.notification_service.repository.NotificationRepository;

@SpringBootTest(properties = {
		"eureka.client.enabled=false",
		"spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost:9/jwks",
		// JavaMailSender is a mock, which the mail health check cannot use.
		"management.health.mail.enabled=false" })
@AutoConfigureMockMvc
class NotificationControllerTests {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private NotificationRepository notifications;

	@MockitoBean
	private JavaMailSender mailSender;

	private static RequestPostProcessor admin() {
		return jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
	}

	/** The customer the emails in setUp were sent to. */
	private static RequestPostProcessor customer() {
		return customer("casey@example.com");
	}

	private static RequestPostProcessor customer(String email) {
		return jwt().jwt(token -> token.claim("email", email))
				.authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
	}

	@BeforeEach
	void setUp() {
		notifications.deleteAll();
		Notification sent = new Notification(201L, Notification.Kind.ORDER_CONFIRMATION, "evt-201",
				"casey@example.com", "Order #201");
		sent.recordAttempt();
		sent.markSent();
		notifications.save(sent);
		Notification unfulfilled = new Notification(201L, Notification.Kind.ORDER_UNFULFILLED, "evt-202",
				"casey@example.com", "Order #201 could not be fulfilled");
		unfulfilled.recordAttempt();
		unfulfilled.markSent();
		notifications.save(unfulfilled);
	}

	@Test
	void requiresAToken() throws Exception {
		mvc.perform(get("/api/notifications")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/notifications/order/201")).andExpect(status().isUnauthorized());
	}

	@Test
	void adminListsAllNotifications() throws Exception {
		mvc.perform(get("/api/notifications").with(admin()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(2))
				.andExpect(jsonPath("$[0].orderId").value(201))
				.andExpect(jsonPath("$[0].status").value("SENT"));
	}

	@Test
	void customerCannotListAllNotifications() throws Exception {
		mvc.perform(get("/api/notifications").with(customer())).andExpect(status().isForbidden());
	}

	@Test
	void customerReadsTheNotificationForAnOrder() throws Exception {
		mvc.perform(get("/api/notifications/order/201").with(customer()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(2))
				.andExpect(jsonPath("$[0].kind").value("ORDER_CONFIRMATION"))
				.andExpect(jsonPath("$[0].recipient").value("casey@example.com"))
				.andExpect(jsonPath("$[0].attempts").value(1))
				.andExpect(jsonPath("$[1].kind").value("ORDER_UNFULFILLED"));
	}

	@Test
	void customerCannotReadAnotherCustomersEmails() throws Exception {
		mvc.perform(get("/api/notifications/order/201").with(customer("someone.else@example.com")))
				.andExpect(status().isNotFound());
		// The email address is compared without regard to case.
		mvc.perform(get("/api/notifications/order/201").with(customer("Casey@Example.com")))
				.andExpect(status().isOk());
	}

	@Test
	void customerWithoutAnEmailClaimSeesNoEmails() throws Exception {
		mvc.perform(get("/api/notifications/order/201")
				.with(jwt().authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"))))
				.andExpect(status().isNotFound());
	}

	@Test
	void adminReadsAnyOrdersEmails() throws Exception {
		mvc.perform(get("/api/notifications/order/201").with(admin()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(2));
	}

	@Test
	void unknownOrderIsNotFound() throws Exception {
		mvc.perform(get("/api/notifications/order/999").with(admin())).andExpect(status().isNotFound());
	}
}
