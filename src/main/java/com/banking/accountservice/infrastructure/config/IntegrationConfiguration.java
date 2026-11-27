package com.banking.accountservice.infrastructure.config;

import com.banking.accountservice.infrastructure.adapter.out.http.ServiceTokenFilter;
import com.banking.accountservice.infrastructure.adapter.out.http.ServiceTokens;
import com.banking.accountservice.infrastructure.correlation.CorrelationId;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import java.time.Clock;
import org.springframework.cloud.circuitbreaker.resilience4j.ReactiveResilience4JCircuitBreakerFactory;
import org.springframework.cloud.circuitbreaker.resilience4j.Resilience4JConfigBuilder;
import org.springframework.cloud.client.circuitbreaker.Customizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * Outbound HTTP: one WebClient pointed at the API Gateway that identifies this service with its
 * token ({@code account.clients.auth}), and the Resilience4j settings every circuit breaker uses
 * (time limit per call and failure thresholds, from {@code account.integration}).
 */
@Configuration
public class IntegrationConfiguration {

  /**
   * WebClient for the calls to other services: its base URL is the API Gateway, it forwards the
   * correlation ID of the request being served and it sends the service token, which it asks Auth
   * Service for through the same Gateway.
   */
  @Bean
  public WebClient gatewayWebClient(
      WebClient.Builder builder, AccountProperties properties, Clock clock) {
    WebClient.Builder gateway =
        builder
            .clone()
            .baseUrl(properties.integration().gatewayBaseUrl().toString())
            .filter(CorrelationId.propagation());
    // The request for a token goes without one: that route of the Gateway is public.
    ServiceTokens tokens = new ServiceTokens(gateway.build(), properties.clients().auth(), clock);
    return gateway.filter(new ServiceTokenFilter(tokens)).build();
  }

  /**
   * Default settings of every circuit breaker: the time limit of a call and the failure thresholds
   * that open the circuit.
   */
  @Bean
  public Customizer<ReactiveResilience4JCircuitBreakerFactory> dependencyCircuitBreakers(
      AccountProperties properties) {
    AccountProperties.Integration integration = properties.integration();
    AccountProperties.CircuitBreaker breaker = integration.circuitBreaker();
    TimeLimiterConfig timeLimiter =
        TimeLimiterConfig.custom()
            .timeoutDuration(integration.timeout())
            .cancelRunningFuture(true)
            .build();
    CircuitBreakerConfig circuitBreaker =
        CircuitBreakerConfig.custom()
            .failureRateThreshold(breaker.failureRateThreshold())
            .slidingWindowSize(breaker.slidingWindowSize())
            .minimumNumberOfCalls(breaker.minimumNumberOfCalls())
            .waitDurationInOpenState(breaker.waitDurationInOpenState())
            .permittedNumberOfCallsInHalfOpenState(breaker.permittedCallsInHalfOpenState())
            .build();
    return factory ->
        factory.configureDefault(
            id ->
                new Resilience4JConfigBuilder(id)
                    .timeLimiterConfig(timeLimiter)
                    .circuitBreakerConfig(circuitBreaker)
                    .build());
  }
}
