package com.certainlyinstock.notification_service.service;

import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;

/**
 * Renders a Thymeleaf template from {@code templates/} and sends it as an HTML email. The SMTP
 * server comes from {@code spring.mail.*} (Mailpit in development).
 *
 * <p>Spring's JavaMailSender is not instrumented, so each send is wrapped in a Micrometer
 * observation: it appears in Zipkin as a "mail send" span under the JMS listener's span, with the
 * template and mail host as tags (not the recipient, which is personal data), and counts as the
 * {@code mail.send} timer in metrics. A failed send marks the span as an error.
 */
@Component
public class HtmlEmailSender {

	/** Date format used in the emails, e.g. "2026-12-07 18:30 UTC". */
	public static final DateTimeFormatter DATE_TIME =
			DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

	static final String OBSERVATION_NAME = "mail.send";

	private final JavaMailSender mailSender;
	private final ITemplateEngine templateEngine;
	private final ObservationRegistry observationRegistry;
	private final String from;
	private final String mailHost;

	public HtmlEmailSender(JavaMailSender mailSender, ITemplateEngine templateEngine,
			ObservationRegistry observationRegistry,
			@Value("${notification.mail.from:no-reply@certainlyinstock.local}") String from,
			@Value("${spring.mail.host:localhost}") String mailHost) {
		this.mailSender = mailSender;
		this.templateEngine = templateEngine;
		this.observationRegistry = observationRegistry;
		this.from = from;
		this.mailHost = mailHost;
	}

	public String render(String template, Map<String, Object> variables) {
		Context context = new Context();
		context.setVariables(variables);
		return templateEngine.process(template, context);
	}

	public void send(String to, String subject, String template, Map<String, Object> variables)
			throws MessagingException {
		MimeMessage message = mailSender.createMimeMessage();
		MimeMessageHelper helper = new MimeMessageHelper(message, StandardCharsets.UTF_8.name());
		helper.setFrom(from);
		helper.setTo(to);
		helper.setSubject(subject);
		helper.setText(render(template, variables), true);
		Observation.createNotStarted(OBSERVATION_NAME, observationRegistry)
				.contextualName("mail send")
				.lowCardinalityKeyValue("mail.template", template)
				.lowCardinalityKeyValue("mail.host", mailHost)
				.observeChecked(() -> mailSender.send(message));
	}
}
