package com.pm.analyticsservice.ai;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class OllamaClient {

  private final RestClient restClient;
  private final String model;
  private final int numThread;

  public record OllamaResponse(String content, String model, long latencyMs) {
  }

  public OllamaClient(
      @Value("${ai.ollama.base-url:http://ollama:11434}") String baseUrl,
      @Value("${ai.ollama.model:llama3.2:3b}") String model,
      @Value("${ai.ollama.num-thread:2}") int numThread,
      @Value("${ai.ollama.timeout-ms:120000}") int timeoutMs) {
    SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
    requestFactory.setConnectTimeout(Duration.ofSeconds(10));
    requestFactory.setReadTimeout(Duration.ofMillis(timeoutMs));
    this.restClient = RestClient.builder()
        .baseUrl(baseUrl)
        .requestFactory(requestFactory)
        .build();
    this.model = model;
    this.numThread = numThread;
  }

  public OllamaResponse summarize(String noteText) {
    long startNanos = System.nanoTime();
    Map<String, Object> body = SummaryPromptBuilder.buildChatRequest(model, noteText, numThread);

    JsonNode response = restClient.post()
        .uri("/api/chat")
        .contentType(MediaType.APPLICATION_JSON)
        .body(body)
        .retrieve()
        .body(JsonNode.class);

    long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
    if (response == null || response.path("message").path("content").isMissingNode()) {
      throw new IllegalStateException("Ollama returned empty message content");
    }
    String content = response.path("message").path("content").asText();
    return new OllamaResponse(content, model, latencyMs);
  }
}
