package com.banking.accountservice.infrastructure.adapter.out.http;

import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import reactor.core.publisher.Mono;

/**
 * Puts the service token on every call that goes through the API Gateway, as {@code Authorization:
 * Bearer}.
 *
 * <p>When the Gateway answers 401 the token is no longer good (Auth Service changed its key, for
 * example): the call is repeated once with a new token. A second 401 reaches the caller, which
 * treats it like any other answer outside the contract. When no token can be obtained the call
 * fails without being sent.
 */
public class ServiceTokenFilter implements ExchangeFilterFunction {

  private final ServiceTokens tokens;

  /**
   * Creates the filter.
   *
   * @param tokens source of the token in use
   */
  public ServiceTokenFilter(ServiceTokens tokens) {
    this.tokens = tokens;
  }

  /**
   * Sends the request with the token in use and, on a 401, once more with a new one.
   *
   * @param request the call to another service
   * @param next the rest of the chain, which sends it
   * @return the answer of the Gateway, or the error of asking for a token
   */
  @Override
  public Mono<ClientResponse> filter(ClientRequest request, ExchangeFunction next) {
    return tokens
        .current()
        .flatMap(
            token ->
                next.exchange(authorized(request, token))
                    .flatMap(
                        response ->
                            response.statusCode().isSameCodeAs(HttpStatus.UNAUTHORIZED)
                                ? response
                                    .releaseBody()
                                    .then(Mono.defer(() -> renewed(token)))
                                    .flatMap(fresh -> next.exchange(authorized(request, fresh)))
                                : Mono.just(response)));
  }

  private Mono<String> renewed(String refusedToken) {
    tokens.refuse(refusedToken);
    return tokens.current();
  }

  private static ClientRequest authorized(ClientRequest request, String token) {
    return ClientRequest.from(request).headers(headers -> headers.setBearerAuth(token)).build();
  }
}
