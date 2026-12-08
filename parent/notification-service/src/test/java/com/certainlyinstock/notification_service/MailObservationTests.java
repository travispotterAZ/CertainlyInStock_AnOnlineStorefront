package com.certainlyinstock.notification_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.IContext;

import com.certainlyinstock.notification_service.service.HtmlEmailSender;

import io.micrometer.common.KeyValue;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

/**
 * Each email send is an observation ("mail.send"), which becomes the "mail send" span in Zipkin.
 * Uses a plain ObservationRegistry with a recording handler; no Spring context or broker.
 */
class MailObservationTests {

	private final List<Observation.Context> stopped = new CopyOnWriteArrayList<>();
	private final JavaMailSender mailSender = mock(JavaMailSender.class);
	private HtmlEmailSender sender;

	@BeforeEach
	void setUp() {
		ObservationRegistry registry = ObservationRegistry.create();
		registry.observationConfig().observationHandler(new ObservationHandler<>() {
			@Override
			public boolean supportsContext(Observation.Context context) {
				return true;
			}

			@Override
			public void onStop(Observation.Context context) {
				stopped.add(context);
			}
		});
		ITemplateEngine templateEngine = mock(ITemplateEngine.class);
		when(templateEngine.process(anyString(), any(IContext.class))).thenReturn("<p>Hello</p>");
		when(mailSender.createMimeMessage()).thenAnswer(inv -> new MimeMessage((Session) null));
		sender = new HtmlEmailSender(mailSender, templateEngine, registry, "no-reply@certainlyinstock.local",
				"mailpit");
	}

	@Test
	void sendIsObservedWithTemplateAndHostButNotTheRecipient() throws Exception {
		sender.send("casey@example.com", "Hi", "mail/order-confirmation", Map.of());

		assertThat(stopped).hasSize(1);
		Observation.Context context = stopped.getFirst();
		assertThat(context.getName()).isEqualTo("mail.send");
		assertThat(context.getContextualName()).isEqualTo("mail send");
		assertThat(context.getLowCardinalityKeyValues()).contains(
				KeyValue.of("mail.template", "mail/order-confirmation"), KeyValue.of("mail.host", "mailpit"));
		assertThat(context.getAllKeyValues()).noneMatch(kv -> kv.getValue().contains("casey@example.com"));
		assertThat(context.getError()).isNull();
	}

	@Test
	void failedSendIsRecordedOnTheObservationAndRethrown() {
		doThrow(new MailSendException("SMTP server unavailable")).when(mailSender).send(any(MimeMessage.class));

		assertThatThrownBy(() -> sender.send("casey@example.com", "Hi", "mail/order-unfulfilled", Map.of()))
				.isInstanceOf(MailSendException.class);

		assertThat(stopped).hasSize(1);
		assertThat(stopped.getFirst().getError()).isInstanceOf(MailSendException.class);
	}
}
