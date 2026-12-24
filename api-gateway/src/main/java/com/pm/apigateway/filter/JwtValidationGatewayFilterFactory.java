package com.pm.apigateway.filter;

import java.time.Duration;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
public class JwtValidationGatewayFilterFactory extends
    AbstractGatewayFilterFactory<Object> {

  static final String USER_EMAIL_HEADER = "X-User-Email";
  static final String USER_ROLE_HEADER = "X-User-Role";

  private final WebClient webClient;
  private final Duration timeout;

  public JwtValidationGatewayFilterFactory(WebClient.Builder webClientBuilder,
      @Value("${auth.service.url}") String authServiceUrl,
      @Value("${auth.service.timeout-ms:3000}") long timeoutMs) {
    this.webClient = webClientBuilder.baseUrl(authServiceUrl).build();
    this.timeout = Duration.ofMillis(timeoutMs);
  }

  @Override
  public GatewayFilter apply(Object config) {
    return (exchange, chain) -> {
      String token =
          exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);

      if (token == null || !token.startsWith("Bearer ")) {
        exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
        return exchange.getResponse().setComplete();
      }

      return webClient.get()
          .uri("/validate")
          .header(HttpHeaders.AUTHORIZATION, token)
          .retrieve()
          .toBodilessEntity()
          .timeout(timeout)
          .flatMap(response -> {
            String email = response.getHeaders().getFirst(USER_EMAIL_HEADER);
            String role = response.getHeaders().getFirst(USER_ROLE_HEADER);
            if (email == null || email.isBlank() || role == null || role.isBlank()) {
              exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
              return Mono.empty();
            }
            // Strip any client-supplied identity headers before attaching verified claims.
            ServerHttpRequest mutatedRequest = exchange.getRequest().mutate()
                .headers(headers -> {
                  headers.remove(USER_EMAIL_HEADER);
                  headers.remove(USER_ROLE_HEADER);
                  headers.set(USER_EMAIL_HEADER, email);
                  headers.set(USER_ROLE_HEADER, role);
                })
                .build();
            return Mono.just(exchange.mutate().request(mutatedRequest).build());
          })
          .onErrorResume(WebClientResponseException.Unauthorized.class, ex -> {
            exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
            return Mono.empty();
          })
          .onErrorResume(
              ex -> ex instanceof TimeoutException
                  || ex instanceof WebClientRequestException
                  || ex instanceof WebClientResponseException,
              ex -> {
                exchange.getResponse().setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
                return Mono.empty();
              })
          .switchIfEmpty(Mono.defer(() -> exchange.getResponse().setComplete().then(Mono.empty())))
          .flatMap(chain::filter);
    };
  }
}
