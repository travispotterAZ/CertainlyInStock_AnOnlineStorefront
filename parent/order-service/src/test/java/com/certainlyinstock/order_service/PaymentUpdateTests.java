package com.certainlyinstock.order_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;

import com.certainlyinstock.order_service.entity.Payment;
import com.certainlyinstock.order_service.repository.OrderRepository;

/** PUT /api/payments/{id} updates the payment in place instead of creating a new one. */
@SpringBootTest(properties = {
		"eureka.client.enabled=false",
		"spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost:9/jwks" })
@AutoConfigureMockMvc
class PaymentUpdateTests {

	private static final String UPDATE = """
			{"orderId":8,"userId":3,"amount":42.50,"paymentMethod":"PAYPAL","status":"REFUNDED",
			 "id":999,"transactionDate":"2000-01-01T00:00:00"}
			""";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private OrderRepository payments;

	@BeforeEach
	void clear() {
		payments.deleteAll();
	}

	@Test
	void updateChangesTheExistingPaymentAndKeepsItsDate() throws Exception {
		Payment original = new Payment(7L, 3L, new BigDecimal("10.00"), "CARD", "COMPLETED");
		LocalDateTime originalDate = LocalDateTime.of(2026, 12, 1, 9, 30);
		original.setTransactionDate(originalDate);
		Long id = payments.save(original).getId();

		mvc.perform(put("/api/payments/" + id).with(admin()).contentType("application/json").content(UPDATE))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.id").value(id))
				.andExpect(jsonPath("$.status").value("REFUNDED"));

		assertThat(payments.count()).isEqualTo(1);
		Payment updated = payments.findById(id).orElseThrow();
		assertThat(updated.getOrderId()).isEqualTo(8L);
		assertThat(updated.getAmount()).isEqualByComparingTo("42.50");
		assertThat(updated.getPaymentMethod()).isEqualTo("PAYPAL");
		assertThat(updated.getStatus()).isEqualTo("REFUNDED");
		assertThat(updated.getTransactionDate()).isEqualTo(originalDate);
	}

	@Test
	void updatingAnUnknownPaymentReturns404WithoutCreatingOne() throws Exception {
		mvc.perform(put("/api/payments/999999").with(admin()).contentType("application/json").content(UPDATE))
				.andExpect(status().isNotFound());

		assertThat(payments.count()).isZero();
	}

	private static org.springframework.test.web.servlet.request.RequestPostProcessor admin() {
		return jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
	}
}
