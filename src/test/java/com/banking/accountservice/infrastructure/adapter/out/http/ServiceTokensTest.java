package com.banking.accountservice.infrastructure.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.banking.accountservice.infrastructure.config.AccountProperties;
import com.banking.accountservice.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

/** The source of tokens alone, with Auth Service replaced by a mock of the HTTP exchange. */
class ServiceTokensTest {

  private static final Instant NOW = Instant.parse("2026-11-20T12:00:00Z");

  private final ExchangeFunction authService = mock(ExchangeFunction.class);
  private final MutableClock clock = new MutableClock(NOW);
  private final AccountProperties.Auth settings =
      new AccountProperties.Auth("account-service", "s3cret", Duration.ofSeconds(60));
  private final ServiceTokens tokens =
      new ServiceTokens(
          WebClient.builder().baseUrl("http://gateway").exchangeFunction(authService).build(),
          settings,
          clock);

  @Test
  void asksAuthServiceWithTheCredentialsOfTheServiceAndKeepsTheToken() {
    when(authService.exchange(any())).thenReturn(token("first", 3600));

    StepVerifier.create(tokens.current()).expectNext("first").verifyComplete();
    StepVerifier.create(tokens.current()).expectNext("first").verifyComplete();

    ArgumentCaptor<ClientRequest> sent = ArgumentCaptor.forClass(ClientRequest.class);
    verify(authService, times(1)).exchange(sent.capture());
    assertThat(sent.getValue().method()).isEqualTo(HttpMethod.POST);
    assertThat(sent.getValue().url()).hasToString("http://gateway/api/v1/auth/service-token");
    assertThat(sent.getValue().headers().getFirst(HttpHeaders.AUTHORIZATION)).isNull();
  }

  @Test
  void replacesTheTokenOneMinuteBeforeItExpires() {
    when(authService.exchange(any())).thenReturn(token("first", 3600), token("second", 3600));
    tokens.current().block();

    clock.advance(Duration.ofSeconds(3539));
    StepVerifier.create(tokens.current()).expectNext("first").verifyComplete();

    clock.advance(Duration.ofSeconds(1));
    StepVerifier.create(tokens.current()).expectNext("second").verifyComplete();
    StepVerifier.create(tokens.current()).expectNext("second").verifyComplete();
    verify(authService, times(2)).exchange(any());
  }

  @Test
  void replacesATokenThatWasRefusedAndOnlyThatOne() {
    when(authService.exchange(any())).thenReturn(token("first", 3600), token("second", 3600));
    tokens.current().block();

    tokens.refuse("first");
    StepVerifier.create(tokens.current()).expectNext("second").verifyComplete();
    // A call that was still using the first token reports it late: the second one stays.
    tokens.refuse("first");
    StepVerifier.create(tokens.current()).expectNext("second").verifyComplete();

    verify(authService, times(2)).exchange(any());
  }

  @Test
  void aRefusalOfAuthServiceIsAnErrorThatIsNotWorthARetry() {
    when(authService.exchange(any()))
        .thenReturn(Mono.just(ClientResponse.create(HttpStatus.UNAUTHORIZED).build()));

    StepVerifier.create(tokens.current())
        .verifyErrorSatisfies(
            failure ->
                assertThat(failure)
                    .isInstanceOfSatisfying(
                        UnexpectedResponseException.class,
                        response -> assertThat(response.retryable()).isFalse()));
  }

  @Test
  void aFailureIsNotKeptAndTheNextCallAsksAgain() {
    when(authService.exchange(any()))
        .thenReturn(
            Mono.just(ClientResponse.create(HttpStatus.SERVICE_UNAVAILABLE).build()),
            token("first", 3600));

    StepVerifier.create(tokens.current())
        .verifyErrorSatisfies(
            failure ->
                assertThat(failure)
                    .isInstanceOfSatisfying(
                        UnexpectedResponseException.class,
                        response -> assertThat(response.retryable()).isTrue()));
    StepVerifier.create(tokens.current()).expectNext("first").verifyComplete();
  }

  @Test
  void anAnswerWithoutATokenOrWithoutItsLifetimeIsOutsideTheContract() {
    when(authService.exchange(any()))
        .thenReturn(
            json("{\"tokenType\":\"Bearer\",\"expiresIn\":3600}"),
            json("{\"accessToken\":\"first\"}"),
            json("{\"accessToken\":\" \",\"expiresIn\":3600}"),
            json("{\"accessToken\":\"first\",\"expiresIn\":0}"),
            Mono.just(ClientResponse.create(HttpStatus.OK).build()));

    for (int i = 0; i < 5; i++) {
      StepVerifier.create(tokens.current()).verifyError(UnexpectedResponseException.class);
    }
  }

  @Test
  void theSecretNeverShowsInTheTextOfTheSettings() {
    assertThat(settings.toString()).contains("account-service").doesNotContain("s3cret");
  }

  private static Mono<ClientResponse> token(String value, long expiresIn) {
    return json(
        "{\"accessToken\":\""
            + value
            + "\",\"tokenType\":\"Bearer\",\"expiresIn\":"
            + expiresIn
            + ",\"roles\":[\"SERVICE\"]}");
  }

  private static Mono<ClientResponse> json(String body) {
    return Mono.just(
        ClientResponse.create(HttpStatus.OK)
            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
            .body(body)
            .build());
  }
}
