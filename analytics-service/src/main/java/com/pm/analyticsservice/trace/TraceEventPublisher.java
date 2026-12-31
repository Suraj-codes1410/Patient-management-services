package com.pm.analyticsservice.trace;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Publishes lightweight metadata-only hop events to trace.events. Never accepts note text.
 */
@Component
public class TraceEventPublisher {

  public static final String TOPIC = "trace.events";
  private static final Logger log = LoggerFactory.getLogger(TraceEventPublisher.class);

  private final KafkaTemplate<String, byte[]> kafkaTemplate;
  private final ObjectMapper objectMapper;

  public TraceEventPublisher(KafkaTemplate<String, byte[]> kafkaTemplate, ObjectMapper objectMapper) {
    this.kafkaTemplate = kafkaTemplate;
    this.objectMapper = objectMapper;
  }

  public void emit(
      UUID traceId,
      UUID jobId,
      UUID patientId,
      String service,
      String hop,
      String status,
      long durationMs) {
    if (traceId == null) {
      return;
    }
    try {
      Map<String, Object> event = new LinkedHashMap<>();
      event.put("traceId", traceId.toString());
      if (jobId != null) {
        event.put("jobId", jobId.toString());
      }
      if (patientId != null) {
        event.put("patientId", patientId.toString());
      }
      event.put("service", service);
      event.put("hop", hop);
      event.put("status", status);
      event.put("durationMs", durationMs);
      event.put("createdAt", Instant.now().toString());
      byte[] bytes = objectMapper.writeValueAsString(event).getBytes(StandardCharsets.UTF_8);
      kafkaTemplate.send(TOPIC, traceId.toString(), bytes)
          .whenComplete((res, ex) -> {
            if (ex != null) {
              log.warn("Failed to emit trace hop {}: {}", hop, ex.getMessage());
            }
          });
    } catch (Exception ex) {
      log.warn("Failed to serialize trace hop {}: {}", hop, ex.getMessage());
    }
  }
}
