package com.pm.patientservice.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Emits metadata-only hops from patient-service to trace.events. Never sends PII or note text.
 */
@Component
public class TraceHopEmitter {

  public static final String TRACE_ID_HEADER = "X-Trace-Id";
  public static final String TOPIC = "trace.events";
  private static final Logger log = LoggerFactory.getLogger(TraceHopEmitter.class);

  private final KafkaTemplate<String, byte[]> kafkaTemplate;
  private final ObjectMapper objectMapper = new ObjectMapper();

  public TraceHopEmitter(ObjectProvider<KafkaTemplate<String, byte[]>> kafkaTemplateProvider) {
    this.kafkaTemplate = kafkaTemplateProvider.getIfAvailable();
  }

  public static String currentTraceId() {
    RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
    if (!(attrs instanceof ServletRequestAttributes servletAttrs)) {
      return null;
    }
    String raw = servletAttrs.getRequest().getHeader(TRACE_ID_HEADER);
    if (raw == null || raw.isBlank()) {
      return null;
    }
    try {
      return UUID.fromString(raw.trim()).toString();
    } catch (IllegalArgumentException ex) {
      return null;
    }
  }

  public void emit(String patientId, String hop, String status, long durationMs) {
    String traceId = currentTraceId();
    if (kafkaTemplate == null || traceId == null) {
      return;
    }
    try {
      Map<String, Object> payload = new LinkedHashMap<>();
      payload.put("traceId", traceId);
      if (patientId != null) {
        payload.put("patientId", patientId);
      }
      payload.put("service", "patient-service");
      payload.put("hop", hop);
      payload.put("status", status);
      payload.put("durationMs", Math.max(durationMs, 0L));
      payload.put("createdAt", Instant.now().toString());
      byte[] bytes = objectMapper.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8);
      kafkaTemplate.send(TOPIC, traceId, bytes)
          .whenComplete((res, ex) -> {
            if (ex != null) {
              log.warn("Failed to emit patient trace hop {}: {}", hop, ex.getMessage());
            }
          });
    } catch (Exception ex) {
      log.warn("Failed to serialize patient trace hop {}: {}", hop, ex.getMessage());
    }
  }
}
