package com.pm.apigateway.filter;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class JwtValidationGatewayFilterFactoryTest {

  private static HttpServer server;
  private static final AtomicInteger statusToReturn = new AtomicInteger(200);
  private static final AtomicInteger delayMillis = new AtomicInteger(0);
  private static final AtomicBoolean sendClaimHeaders = new AtomicBoolean(true);
  private static final AtomicReference<String> roleToReturn = new AtomicReference<>("USER");
  private static String baseUrl;

  @BeforeAll
  static void startStubAuthServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/validate", exchange -> {
      int delay = delayMillis.get();
      if (delay > 0) {
        try {
          Thread.sleep(delay);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
      }
      if (statusToReturn.get() == 200 && sendClaimHeaders.get()) {
        exchange.getResponseHeaders().add("X-User-Email", "user@example.com");
        exchange.getResponseHeaders().add("X-User-Role", roleToReturn.get());
      }
      exchange.sendResponseHeaders(statusToReturn.get(), -1);
      exchange.close();
    });
    server.start();
    baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
  }

  @AfterAll
  static void stopStubAuthServer() {
    server.stop(0);
  }

  @Test
  void returnsUnauthorizedWhenAuthorizationHeaderIsMissing() {
    GatewayFilter filter = newFilter(baseUrl);
    MockServerWebExchange exchange = MockServerWebExchange.from(
        MockServerHttpRequest.get("/api/patients").build());
    GatewayFilterChain chain = ex -> Mono.error(new AssertionError("Chain must not be called"));

    StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

    assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
  }

  @Test
  void forwardsVerifiedHeadersAndStripsSpoofedHeaders() {
    statusToReturn.set(200);
    delayMillis.set(0);
    sendClaimHeaders.set(true);
    roleToReturn.set("USER");
    GatewayFilter filter = newFilter(baseUrl);
    MockServerWebExchange exchange = MockServerWebExchange.from(
        MockServerHttpRequest.get("/api/patients")
            .header(HttpHeaders.AUTHORIZATION, "Bearer valid-token")
            .header("X-User-Email", "spoofed@evil.com")
            .header("X-User-Role", "ADMIN")
            .build());
    AtomicReference<HttpHeaders> forwardedHeaders = new AtomicReference<>();
    GatewayFilterChain chain = ex -> {
      forwardedHeaders.set(ex.getRequest().getHeaders());
      return Mono.empty();
    };

    StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

    assertThat(forwardedHeaders.get()).isNotNull();
    assertThat(forwardedHeaders.get().get("X-User-Email")).containsExactly("user@example.com");
    assertThat(forwardedHeaders.get().get("X-User-Role")).containsExactly("USER");
  }

  @Test
  void returnsUnauthorizedWhenValidateOmitsClaimHeaders() {
    statusToReturn.set(200);
    delayMillis.set(0);
    sendClaimHeaders.set(false);
    GatewayFilter filter = newFilter(baseUrl);
    MockServerWebExchange exchange = MockServerWebExchange.from(
        MockServerHttpRequest.get("/api/patients")
            .header(HttpHeaders.AUTHORIZATION, "Bearer valid-token")
            .build());
    GatewayFilterChain chain = ex -> Mono.error(new AssertionError("Chain must not be called"));

    StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

    assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
  }

  @Test
  void returnsUnauthorizedWhenAuthServiceRejectsToken() {
    statusToReturn.set(401);
    delayMillis.set(0);
    GatewayFilter filter = newFilter(baseUrl);
    MockServerWebExchange exchange = MockServerWebExchange.from(
        MockServerHttpRequest.get("/api/patients")
            .header(HttpHeaders.AUTHORIZATION, "Bearer invalid-token")
            .build());
    GatewayFilterChain chain = ex -> Mono.error(new AssertionError("Chain must not be called"));

    StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

    assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
  }

  @Test
  void returnsServiceUnavailableWhenAuthServiceIsUnreachable() {
    GatewayFilter filter = newFilter("http://127.0.0.1:1");
    MockServerWebExchange exchange = MockServerWebExchange.from(
        MockServerHttpRequest.get("/api/patients")
            .header(HttpHeaders.AUTHORIZATION, "Bearer some-token")
            .build());
    GatewayFilterChain chain = ex -> Mono.error(new AssertionError("Chain must not be called"));

    StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

    assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
  }

  @Test
  void returnsServiceUnavailableWhenAuthServiceTimesOut() {
    statusToReturn.set(200);
    delayMillis.set(400);
    sendClaimHeaders.set(true);
    try {
      GatewayFilter filter = newFilter(baseUrl, 100L);
      MockServerWebExchange exchange = MockServerWebExchange.from(
          MockServerHttpRequest.get("/api/patients")
              .header(HttpHeaders.AUTHORIZATION, "Bearer slow-token")
              .build());
      GatewayFilterChain chain = ex -> Mono.error(new AssertionError("Chain must not be called"));

      StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

      assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    } finally {
      delayMillis.set(0);
    }
  }

  private GatewayFilter newFilter(String url) {
    return newFilter(url, 3000L);
  }

  private GatewayFilter newFilter(String url, long timeoutMs) {
    return new JwtValidationGatewayFilterFactory(WebClient.builder(), url, timeoutMs)
        .apply(new Object());
  }
}
