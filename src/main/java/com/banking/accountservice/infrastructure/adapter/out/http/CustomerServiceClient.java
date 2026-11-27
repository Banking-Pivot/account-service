package com.banking.accountservice.infrastructure.adapter.out.http;

import com.banking.accountservice.application.model.CustomerSnapshot;
import com.banking.accountservice.application.port.out.CustomerDirectoryPort;
import com.banking.accountservice.domain.model.enums.CustomerProfile;
import com.banking.accountservice.domain.model.enums.CustomerType;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * Customer Service through the API Gateway: {@code GET /api/v1/customers/{customerId}} of {@code
 * customer-api.yml}.
 *
 * <ul>
 *   <li>200: the customer, ACTIVE or INACTIVE.
 *   <li>404 with code CUSTOMER_NOT_FOUND: the customer does not exist (empty result).
 *   <li>Anything else, including a 404 without that code (for example a missing Gateway route), a
 *       5xx, a body outside the contract, a timeout or an open circuit: {@code
 *       DependencyUnavailableException}.
 * </ul>
 */
@Component
public class CustomerServiceClient implements CustomerDirectoryPort {

  static final String DEPENDENCY = "Customer Service";
  static final String CIRCUIT_BREAKER = "customer-service";
  private static final String NOT_FOUND_CODE = "CUSTOMER_NOT_FOUND";

  private final WebClient gateway;
  private final DependencyGuard guard;

  public CustomerServiceClient(WebClient gatewayWebClient, DependencyGuard guard) {
    this.gateway = gatewayWebClient;
    this.guard = guard;
  }

  @Override
  public Mono<CustomerSnapshot> findById(UUID customerId) {
    Mono<CustomerSnapshot> call =
        gateway
            .get()
            .uri("/api/v1/customers/{customerId}", customerId)
            .accept(MediaType.APPLICATION_JSON)
            .exchangeToMono(this::read);
    return guard.run(CIRCUIT_BREAKER, DEPENDENCY, call);
  }

  private Mono<CustomerSnapshot> read(ClientResponse response) {
    if (response.statusCode().isSameCodeAs(HttpStatus.OK)) {
      return response
          .bodyToMono(CustomerPayload.class)
          .switchIfEmpty(Mono.error(() -> new UnexpectedResponseException("Empty customer body.")))
          .map(CustomerPayload::toSnapshot);
    }
    if (response.statusCode().isSameCodeAs(HttpStatus.NOT_FOUND)) {
      return response
          .bodyToMono(ErrorPayload.class)
          .defaultIfEmpty(new ErrorPayload(null))
          .flatMap(
              error ->
                  NOT_FOUND_CODE.equals(error.code())
                      ? Mono.<CustomerSnapshot>empty()
                      : Mono.error(
                          new UnexpectedResponseException("404 without " + NOT_FOUND_CODE + ".")));
    }
    return response
        .releaseBody()
        .then(Mono.error(UnexpectedResponseException.ofStatus(response.statusCode())));
  }

  /** Fields of {@code CustomerResponse} that Account Service uses. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record CustomerPayload(
      UUID id,
      String type,
      String profile,
      String status,
      String documentType,
      String documentNumber) {

    CustomerSnapshot toSnapshot() {
      boolean active = isActive(status);
      if (isBlank(documentType) || isBlank(documentNumber)) {
        throw new UnexpectedResponseException("Customer without identity document.");
      }
      return new CustomerSnapshot(
          id,
          CustomerType.valueOf(type),
          CustomerProfile.valueOf(profile),
          active,
          documentType,
          documentNumber);
    }

    private static boolean isBlank(String value) {
      return value == null || value.isBlank();
    }

    /** ACTIVE or INACTIVE; any other status is outside the contract. */
    private static boolean isActive(String status) {
      return switch (String.valueOf(status)) {
        case "ACTIVE" -> true;
        case "INACTIVE" -> false;
        default -> throw new UnexpectedResponseException("Unknown customer status.");
      };
    }
  }

  /** Code of {@code ErrorResponse}. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record ErrorPayload(String code) {}
}
