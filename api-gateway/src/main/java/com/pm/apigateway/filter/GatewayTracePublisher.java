package com.pm.apigateway.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Non-blocking metadata-only hop emitter for trace.events. Never logs or sends request bodies.
 */
@Component
public class GatewayTracePublisher {

  static final String TOPIC = "trace.events";
  private static final Logger log = LoggerFactory.getLogger(GatewayTracePublisher.class);

  private final KafkaTemplate<String, byte[]> kafkaTemplate;
  private final ObjectMapper objectMapper = new ObjectMapper();

  public GatewayTracePublisher(ObjectProvider<KafkaTemplate<String, byte[]>> kafkaTemplateProvider) {
    this.kafkaTemplate = kafkaTemplateProvider.getIfAvailable();
  }

  public void emit(String traceId, String hop, String status, long durationMs) {
    if (kafkaTemplate == null || traceId == null || traceId.isBlank()) {
      return;
    }
    try {
      Map<String, Object> payload = new LinkedHashMap<>();
      payload.put("traceId", traceId);
      payload.put("service", "api-gateway");
      payload.put("hop", hop);
      payload.put("status", status);
      payload.put("durationMs", Math.max(durationMs, 0L));
      payload.put("createdAt", Instant.now().toString());
      byte[] bytes = objectMapper.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8);
      kafkaTemplate.send(TOPIC, traceId, bytes)
          .whenComplete((res, ex) -> {
            if (ex != null) {
              log.warn("Failed to emit gateway trace hop {}: {}", hop, ex.getMessage());
            }
          });
    } catch (Exception ex) {
      log.warn("Failed to serialize gateway trace hop {}: {}", hop, ex.getMessage());
    }
  }
}
