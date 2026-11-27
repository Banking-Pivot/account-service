package com.banking.accountservice.infrastructure.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Duration;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * {@code account.*} settings, served by the Config Server ({@code account-service.yml}). Fees,
 * limits and minimums are not here: they belong to the catalog of Product Service.
 *
 * @param businessZone time zone of business dates: monthly quota, fixed-term day, reports
 */
@Validated
@ConfigurationProperties("account")
public record AccountProperties(
    @NotNull ZoneId businessZone,
    @NotNull @Valid Integration integration,
    @NotNull @Valid Clients clients,
    @NotNull @Valid @DefaultValue Messaging messaging) {

  /**
   * Who this service is for the others.
   *
   * @param auth credentials it presents to Auth Service
   */
  public record Clients(@NotNull @Valid Auth auth) {}

  /**
   * Credentials of this service in Auth Service, which it exchanges for the token it sends to the
   * API Gateway on every call to another service.
   *
   * @param clientId name Auth Service knows this service by
   * @param clientSecret secret of that client; it comes from Vault, never from the Config Server
   * @param refreshBefore how long before a token expires the service asks for the next one
   */
  public record Auth(
      @NotBlank @DefaultValue("account-service") String clientId,
      @NotBlank String clientSecret,
      @NotNull @DefaultValue("60s") Duration refreshBefore) {

    /** Without the secret, so that it never reaches a log. */
    @Override
    public String toString() {
      return "Auth[clientId=" + clientId + ", refreshBefore=" + refreshBefore + "]";
    }
  }

  /**
   * Commands received from other services over Kafka and the answers sent back.
   *
   * @param commandsTopic topic the commands for this service arrive on, keyed by account
   * @param repliesTopic topic the answers go to when the command names none: the one of Transaction
   *     Service, keyed by transaction
   * @param replyTopics the other topics a command may ask its answer on; a command that names any
   *     other topic is skipped
   * @param retryInterval wait before a command that failed for a technical reason is handled again
   * @param maxRetries times such a command is handled again before it is logged and skipped;
   *     Transaction Service sends it again later
   * @param handlingTimeout limit for handling one command, the answer included
   */
  public record Messaging(
      @NotBlank @DefaultValue("banking.account.commands") String commandsTopic,
      @NotBlank @DefaultValue("banking.transaction.replies") String repliesTopic,
      @NotNull @DefaultValue("banking.card.replies") Set<@NotBlank String> replyTopics,
      @NotNull @DefaultValue("1s") Duration retryInterval,
      @DefaultValue("3") @Min(0) int maxRetries,
      @NotNull @DefaultValue("10s") Duration handlingTimeout) {

    /**
     * Whether a command may ask for its answer there.
     *
     * @param replyTo topic named by the command, {@code null} when it names none
     */
    public boolean allowsReplyTo(String replyTo) {
      return replyTo == null || replyTo.equals(repliesTopic) || replyTopics.contains(replyTo);
    }

    /**
     * Topic the answer to a command goes to.
     *
     * @param replyTo topic named by the command, {@code null} when it names none
     */
    public String replyTopicOf(String replyTo) {
      return replyTo == null ? repliesTopic : replyTo;
    }

    /** Every topic this service answers on, the one of Transaction Service first. */
    public Set<String> allReplyTopics() {
      Set<String> topics = new LinkedHashSet<>();
      topics.add(repliesTopic);
      topics.addAll(replyTopics);
      return topics;
    }
  }

  /**
   * Calls to other services, always through the API Gateway.
   *
   * @param timeout limit per call, retries included, before the answer counts as unavailable
   */
  public record Integration(
      @NotNull URI gatewayBaseUrl,
      @NotNull @DefaultValue("2s") Duration timeout,
      @NotNull @Valid @DefaultValue CircuitBreaker circuitBreaker,
      @NotNull @Valid @DefaultValue Retry retry) {}

  /**
   * Retries of a call that failed fast (connection refused, 5xx answer), within the timeout of the
   * call: the wait grows by the multiplier after every attempt.
   *
   * @param maxAttempts attempts in total, the first one included
   * @param waitDuration wait before the second attempt
   */
  public record Retry(
      @DefaultValue("3") @Min(1) int maxAttempts,
      @DefaultValue("200ms") @NotNull Duration waitDuration,
      @DefaultValue("2") @DecimalMin("1") double backoffMultiplier) {}

  /**
   * Resilience4j circuit breaker shared by the Customer, Credit and Product calls (one instance
   * each).
   */
  public record CircuitBreaker(
      @DefaultValue("50") @Min(1) @Max(100) float failureRateThreshold,
      @DefaultValue("10") @Min(1) int slidingWindowSize,
      @DefaultValue("5") @Min(1) int minimumNumberOfCalls,
      @DefaultValue("10s") @NotNull Duration waitDurationInOpenState,
      @DefaultValue("2") @Min(1) int permittedCallsInHalfOpenState) {}
}
