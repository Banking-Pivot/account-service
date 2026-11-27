package com.banking.accountservice.infrastructure.adapter.out.http;

import com.banking.accountservice.application.port.out.CreditCardPort;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.net.URI;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriBuilder;
import reactor.core.publisher.Mono;

/**
 * Credit Service through the API Gateway.
 *
 * <p>This client relies on the list of credits, {@code GET /api/v1/credits}, which answers 200 with
 * a page whose {@code totalElements} counts the matching credits:
 *
 * <ul>
 *   <li>{@code ?customerId=&type=CREDIT_CARD&status=ACTIVE&size=1}: the active credit cards of the
 *       customer.
 *   <li>{@code ?customerId=&overdue=true&size=1}: the credits of the customer with debt past its
 *       due date.
 * </ul>
 *
 * <p>A customer without matching credits gets 200 with zero, never 404. Any other answer, a timeout
 * or an open circuit is {@code DependencyUnavailableException}.
 */
@Component
public class CreditServiceClient implements CreditCardPort {

  static final String DEPENDENCY = "Credit Service";
  static final String CIRCUIT_BREAKER = "credit-service";
  private static final String CREDITS_PATH = "/api/v1/credits";
  private static final String CUSTOMER_ID = "customerId";
  private static final String SIZE = "size";

  private final WebClient gateway;
  private final DependencyGuard guard;

  public CreditServiceClient(WebClient gatewayWebClient, DependencyGuard guard) {
    this.gateway = gatewayWebClient;
    this.guard = guard;
  }

  @Override
  public Mono<Boolean> hasActiveCreditCard(UUID customerId) {
    return anyCredit(
        uri ->
            uri.path(CREDITS_PATH)
                .queryParam(CUSTOMER_ID, customerId)
                .queryParam("type", "CREDIT_CARD")
                .queryParam("status", "ACTIVE")
                .queryParam(SIZE, 1)
                .build());
  }

  @Override
  public Mono<Boolean> hasOverdueDebt(UUID customerId) {
    return anyCredit(
        uri ->
            uri.path(CREDITS_PATH)
                .queryParam(CUSTOMER_ID, customerId)
                .queryParam("overdue", true)
                .queryParam(SIZE, 1)
                .build());
  }

  /** Whether the list of credits has at least one match for the query. */
  private Mono<Boolean> anyCredit(Function<UriBuilder, URI> query) {
    Mono<Boolean> call =
        gateway.get().uri(query).accept(MediaType.APPLICATION_JSON).exchangeToMono(this::read);
    return guard.run(CIRCUIT_BREAKER, DEPENDENCY, call);
  }

  private Mono<Boolean> read(ClientResponse response) {
    if (!response.statusCode().isSameCodeAs(HttpStatus.OK)) {
      return response
          .releaseBody()
          .then(Mono.error(UnexpectedResponseException.ofStatus(response.statusCode())));
    }
    return response
        .bodyToMono(CreditPagePayload.class)
        .filter(page -> page.totalElements() != null && page.totalElements() >= 0)
        .switchIfEmpty(
            Mono.error(() -> new UnexpectedResponseException("Credit page without totalElements.")))
        .map(page -> page.totalElements() > 0);
  }

  /** Field of the credit page that Account Service uses. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record CreditPagePayload(Long totalElements) {}
}
