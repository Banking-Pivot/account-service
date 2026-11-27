package com.banking.accountservice.infrastructure.adapter.out.http;

import com.banking.accountservice.infrastructure.config.AccountProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * The token this service presents to the API Gateway on its calls to other services: {@code POST
 * /api/v1/auth/service-token} of Auth Service, asked with the client ID and the secret of this
 * service.
 *
 * <p>One token serves every call until shortly before it expires, or until the Gateway refuses it;
 * then the next call asks for a new one. Calls that arrive while a token is being asked for wait
 * for that same answer. A failure to get a token is not kept: the next call asks again.
 */
public class ServiceTokens {

  static final String TOKEN_PATH = "/api/v1/auth/service-token";

  private static final Logger LOG = LoggerFactory.getLogger(ServiceTokens.class);

  private final WebClient gateway;
  private final AccountProperties.Auth settings;
  private final Clock clock;
  private final AtomicReference<String> refused = new AtomicReference<>();
  private final Mono<ServiceToken> current;

  /**
   * Creates the source of tokens.
   *
   * @param gateway client pointed at the API Gateway that sends no token itself
   * @param settings client ID, secret and how long before its expiry a token is replaced
   * @param clock tells when a token is about to expire
   */
  public ServiceTokens(WebClient gateway, AccountProperties.Auth settings, Clock clock) {
    this.gateway = gateway;
    this.settings = settings;
    this.clock = clock;
    this.current = Mono.defer(this::request).cacheInvalidateIf(this::mustBeReplaced);
  }

  /**
   * The token to send now: the one in use, or a new one when there is none, it is about to expire
   * or it was refused.
   *
   * @return the token, or the error of the request for a new one
   */
  public Mono<String> current() {
    return current.map(ServiceToken::value);
  }

  /**
   * Tells that the Gateway answered 401 to this token, so the next call gets a new one.
   *
   * @param token the token that was refused
   */
  public void refuse(String token) {
    refused.set(token);
  }

  private boolean mustBeReplaced(ServiceToken token) {
    return token.value().equals(refused.get())
        || !clock.instant().plus(settings.refreshBefore()).isBefore(token.expiresAt());
  }

  private Mono<ServiceToken> request() {
    return gateway
        .post()
        .uri(TOKEN_PATH)
        .contentType(MediaType.APPLICATION_JSON)
        .accept(MediaType.APPLICATION_JSON)
        .bodyValue(Map.of("clientId", settings.clientId(), "clientSecret", settings.clientSecret()))
        .exchangeToMono(this::read)
        .doOnNext(
            token ->
                LOG.info(
                    "Service token obtained. clientId={}, expiresAt={}",
                    settings.clientId(),
                    token.expiresAt()));
  }

  private Mono<ServiceToken> read(ClientResponse response) {
    if (!response.statusCode().isSameCodeAs(HttpStatus.OK)) {
      return response
          .releaseBody()
          .then(Mono.error(UnexpectedResponseException.ofStatus(response.statusCode())));
    }
    Instant askedAt = clock.instant();
    return response
        .bodyToMono(TokenPayload.class)
        .filter(TokenPayload::isUsable)
        .switchIfEmpty(Mono.error(() -> new UnexpectedResponseException("Unusable token body.")))
        .map(
            payload ->
                new ServiceToken(
                    payload.accessToken(), askedAt.plus(Duration.ofSeconds(payload.expiresIn()))));
  }

  /** A token and the moment it stops being valid. */
  private record ServiceToken(String value, Instant expiresAt) {}

  /** Fields of the token response that this service uses. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record TokenPayload(String accessToken, Long expiresIn) {

    boolean isUsable() {
      return accessToken != null && !accessToken.isBlank() && expiresIn != null && expiresIn > 0;
    }
  }
}
