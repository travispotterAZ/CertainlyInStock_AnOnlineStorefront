package com.certainlyinstock.api_gateway.filter;

import io.micrometer.observation.Observation;
import io.micrometer.observation.contextpropagation.ObservationThreadLocalAccessor;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.handler.TracingObservationHandler;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
@ConditionalOnProperty(
        name = "app.tracing.correlation-header.enabled",
        havingValue = "true"
)
public class CorrelationIdFilter implements GlobalFilter, Ordered {

    private static final String CORRELATION_ID_HEADER = "X-Correlation-ID";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange,
                             GatewayFilterChain chain) {

        return Mono.deferContextual(contextView -> {

            Observation observation = contextView.getOrDefault(
                    ObservationThreadLocalAccessor.KEY, null
            );

            if (observation != null) {
                TracingObservationHandler.TracingContext tracingContext =
                        observation.getContext().get(
                                TracingObservationHandler.TracingContext.class
                        );

                if (tracingContext != null) {
                    Span span = tracingContext.getSpan();

                    if (span != null) {
                        exchange.getResponse()
                                .getHeaders()
                                .set(
                                        CORRELATION_ID_HEADER,
                                        span.context().traceId()
                                );
                    }
                }
            }

            return chain.filter(exchange);
        });
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}