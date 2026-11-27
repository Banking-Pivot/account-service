package com.banking.accountservice.infrastructure.adapter.out.http;

import com.banking.accountservice.application.port.out.ProductCatalogPort;
import com.banking.accountservice.domain.model.Amounts;
import com.banking.accountservice.domain.model.enums.AccountProduct;
import com.banking.accountservice.domain.model.enums.AccountType;
import com.banking.accountservice.domain.model.enums.CurrencyCode;
import com.banking.accountservice.domain.model.enums.CustomerProfile;
import com.banking.accountservice.domain.model.enums.CustomerType;
import com.banking.accountservice.domain.model.vo.CatalogProduct;
import com.banking.accountservice.domain.model.vo.ProductEligibility;
import com.banking.accountservice.domain.model.vo.ProductPolicy;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * Product Service through the API Gateway: {@code GET /api/v1/products/{productCode}} of {@code
 * product-api.yml}. The product code is the name of the {@link AccountProduct}.
 *
 * <ul>
 *   <li>200: the product, ACTIVE or RETIRED, with its eligibility and terms.
 *   <li>Anything else is {@code DependencyUnavailableException}: a 404 (the catalog always holds
 *       the products this service operates), a 5xx, a timeout, an open circuit, or a body this
 *       service cannot apply, such as another family, a missing currency or terms that contradict
 *       the family.
 * </ul>
 */
@Component
public class ProductServiceClient implements ProductCatalogPort {

  static final String DEPENDENCY = "Product Service";
  static final String CIRCUIT_BREAKER = "product-service";

  private final WebClient gateway;
  private final DependencyGuard guard;

  public ProductServiceClient(WebClient gatewayWebClient, DependencyGuard guard) {
    this.gateway = gatewayWebClient;
    this.guard = guard;
  }

  @Override
  public Mono<CatalogProduct> find(AccountProduct product) {
    Mono<CatalogProduct> call =
        gateway
            .get()
            .uri("/api/v1/products/{productCode}", product.name())
            .accept(MediaType.APPLICATION_JSON)
            .exchangeToMono(response -> read(response, product));
    return guard.run(CIRCUIT_BREAKER, DEPENDENCY, call);
  }

  private Mono<CatalogProduct> read(ClientResponse response, AccountProduct product) {
    if (response.statusCode().isSameCodeAs(HttpStatus.OK)) {
      return response
          .bodyToMono(ProductPayload.class)
          .switchIfEmpty(Mono.error(() -> new UnexpectedResponseException("Empty product body.")))
          .map(payload -> payload.toCatalogProduct(product));
    }
    return response
        .releaseBody()
        .then(Mono.error(UnexpectedResponseException.ofStatus(response.statusCode())));
  }

  /** Fields of {@code ProductResponse} that Account Service uses. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record ProductPayload(
      String code,
      String family,
      String status,
      EligibilityPayload eligibility,
      TermsPayload terms) {

    CatalogProduct toCatalogProduct(AccountProduct product) {
      if (!product.name().equals(code) || !product.type().name().equals(family)) {
        throw new UnexpectedResponseException(
            "Product " + code + "/" + family + " is not " + product + ".");
      }
      if (eligibility == null || terms == null) {
        throw new UnexpectedResponseException("Product without eligibility or terms.");
      }
      boolean offered = isOffered(status);
      try {
        Map<CurrencyCode, ProductPolicy> policies = new EnumMap<>(CurrencyCode.class);
        for (CurrencyCode currency : CurrencyCode.values()) {
          policies.put(currency, terms.toPolicy(product, currency));
        }
        return new CatalogProduct(product, offered, eligibility.toEligibility(), policies);
      } catch (IllegalArgumentException | NullPointerException invalid) {
        throw new UnexpectedResponseException(
            "Product terms cannot be applied: " + invalid.getMessage());
      }
    }

    /** ACTIVE is offered and RETIRED is not; any other status is outside the contract. */
    private static boolean isOffered(String status) {
      return switch (String.valueOf(status)) {
        case "ACTIVE" -> true;
        case "RETIRED" -> false;
        default -> throw new UnexpectedResponseException("Unknown product status.");
      };
    }
  }

  /** {@code ProductEligibility} of the contract. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record EligibilityPayload(
      List<String> customerTypes, String requiredProfile, Boolean requiresCreditCard) {

    ProductEligibility toEligibility() {
      return new ProductEligibility(
          customerTypes.stream().map(CustomerType::valueOf).collect(Collectors.toSet()),
          requiredProfile == null ? null : CustomerProfile.valueOf(requiredProfile),
          Boolean.TRUE.equals(requiresCreditCard));
    }
  }

  /** {@code ProductTerms} of the contract: amounts per currency code. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record TermsPayload(
      Map<String, BigDecimal> openingMinimum,
      Integer freeMonthlyMovements,
      Map<String, BigDecimal> movementFee,
      Integer monthlyMovementLimit,
      Map<String, BigDecimal> monthlyMaintenanceFee,
      Map<String, BigDecimal> minimumDailyAverageBalance,
      Integer operationDayOfMonth) {

    ProductPolicy toPolicy(AccountProduct product, CurrencyCode currency) {
      // The catalog has no limit for fixed term: it is always one movement per month.
      Integer limit =
          product.type() == AccountType.FIXED_TERM
              ? Integer.valueOf(ProductPolicy.FIXED_TERM_MONTHLY_LIMIT)
              : monthlyMovementLimit;
      return new ProductPolicy(
          product,
          currency,
          required(openingMinimum, currency, "opening minimum"),
          freeMonthlyMovements,
          required(movementFee, currency, "movement fee"),
          limit,
          monthlyMaintenanceFee == null
              ? Amounts.ZERO
              : required(monthlyMaintenanceFee, currency, "maintenance fee"),
          minimumDailyAverageBalance == null
              ? null
              : required(minimumDailyAverageBalance, currency, "minimum daily average balance"),
          operationDayOfMonth);
    }

    private static BigDecimal required(
        Map<String, BigDecimal> amounts, CurrencyCode currency, String name) {
      BigDecimal amount = amounts == null ? null : amounts.get(currency.name());
      if (amount == null) {
        throw new IllegalArgumentException("The " + name + " in " + currency + " is missing.");
      }
      return amount;
    }
  }
}
