package com.banking.accountservice.infrastructure.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

/** The filter alone, with the source of tokens and the rest of the chain replaced by mocks. */
class ServiceTokenFilterTest {

  private final ServiceTokens tokens = mock(ServiceTokens.class);
  private final ExchangeFunction next = mock(ExchangeFunction.class);
  private final ServiceTokenFilter filter = new ServiceTokenFilter(tokens);
  private final ClientRequest request =
      ClientRequest.create(HttpMethod.GET, URI.create("http://gateway/api/v1/customers/1"))
          .header("X-Correlation-ID", "abc")
          .build();

  @Test
  void sendsTheRequestWithTheTokenInUse() {
    when(tokens.current()).thenReturn(Mono.just("first"));
    when(next.exchange(any())).thenReturn(Mono.just(response(HttpStatus.OK)));

    StepVerifier.create(filter.filter(request, next))
        .assertNext(response -> assertThat(response.statusCode()).isEqualTo(HttpStatus.OK))
        .verifyComplete();

    ClientRequest sent = sentRequests(1).get(0);
    assertThat(sent.headers().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer first");
    assertThat(sent.headers().getFirst("X-Correlation-ID")).isEqualTo("abc");
    assertThat(sent.url()).isEqualTo(request.url());
    verify(tokens, never()).refuse(any());
  }

  @Test
  void aRefusedTokenIsReportedAndTheRequestRepeatedOnceWithANewOne() {
    when(tokens.current()).thenReturn(Mono.just("first"), Mono.just("second"));
    when(next.exchange(any()))
        .thenReturn(
            Mono.just(response(HttpStatus.UNAUTHORIZED)), Mono.just(response(HttpStatus.OK)));

    StepVerifier.create(filter.filter(request, next))
        .assertNext(response -> assertThat(response.statusCode()).isEqualTo(HttpStatus.OK))
        .verifyComplete();

    verify(tokens).refuse("first");
    assertThat(sentRequests(2))
        .extracting(sent -> sent.headers().getFirst(HttpHeaders.AUTHORIZATION))
        .containsExactly("Bearer first", "Bearer second");
  }

  @Test
  void aSecondRefusalReachesTheCaller() {
    when(tokens.current()).thenReturn(Mono.just("first"), Mono.just("second"));
    when(next.exchange(any())).thenReturn(Mono.just(response(HttpStatus.UNAUTHORIZED)));

    StepVerifier.create(filter.filter(request, next))
        .assertNext(
            response -> assertThat(response.statusCode()).isEqualTo(HttpStatus.UNAUTHORIZED))
        .verifyComplete();

    verify(next, times(2)).exchange(any());
    verify(tokens, times(1)).refuse(any());
  }

  @Test
  void withoutATokenNothingIsSent() {
    when(tokens.current()).thenReturn(Mono.error(new IllegalStateException("no token")));

    StepVerifier.create(filter.filter(request, next)).verifyError(IllegalStateException.class);

    verify(next, never()).exchange(any());
  }

  private List<ClientRequest> sentRequests(int count) {
    ArgumentCaptor<ClientRequest> sent = ArgumentCaptor.forClass(ClientRequest.class);
    verify(next, times(count)).exchange(sent.capture());
    return sent.getAllValues();
  }

  private static ClientResponse response(HttpStatus status) {
    return ClientResponse.create(status).build();
  }
}
