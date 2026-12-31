package com.pm.analyticsservice.trace;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pm.analyticsservice.domain.TraceEvent;
import com.pm.analyticsservice.domain.TraceEventRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;

/**
 * Consumes metadata-only hops from trace.events and persists them to trace_events.
 * Unknown fields (including any accidental noteText) are ignored and never persisted.
 */
@Service
public class TraceKafkaConsumer {

  private static final Logger log = LoggerFactory.getLogger(TraceKafkaConsumer.class);

  private final TraceEventRepository traceEventRepository;
  private final ObjectMapper objectMapper;

  public TraceKafkaConsumer(TraceEventRepository traceEventRepository, ObjectMapper objectMapper) {
    this.traceEventRepository = traceEventRepository;
    this.objectMapper = objectMapper;
  }

  @KafkaListener(topics = TraceEventPublisher.TOPIC, groupId = "analytics-trace-consumer")
  public void consume(byte[] payload) {
    try {
      String json = new String(payload, StandardCharsets.UTF_8);
      JsonNode node = objectMapper.readTree(json);
      UUID traceId = parseUuid(node, "traceId");
      if (traceId == null) {
        log.warn("Skipping trace event without valid traceId");
        return;
      }
      UUID jobId = parseUuid(node, "jobId");
      UUID patientId = parseUuid(node, "patientId");
      String service = truncate(node.path("service").asText("unknown"), 64);
      String hop = truncate(node.path("hop").asText("unknown"), 64);
      String status = truncate(node.path("status").asText("OK"), 32);
      long durationMs = node.path("durationMs").asLong(0L);
      Instant createdAt = parseInstant(node.path("createdAt").asText(null));

      traceEventRepository.save(
          new TraceEvent(UUID.randomUUID(), traceId, jobId, patientId, service, hop, status,
              Math.max(durationMs, 0L), createdAt));
    } catch (Exception ex) {
      log.warn("Skipping malformed trace.events payload: {}", ex.getMessage());
    }
  }

  private static UUID parseUuid(JsonNode node, String field) {
    String val = node.path(field).asText(null);
    if (val == null || val.isBlank()) {
      return null;
    }
    try {
      return UUID.fromString(val);
    } catch (IllegalArgumentException ex) {
      return null;
    }
  }

  private static Instant parseInstant(String value) {
    if (value == null || value.isBlank()) {
      return Instant.now();
    }
    try {
      return Instant.parse(value);
    } catch (Exception ex) {
      return Instant.now();
    }
  }

  private static String truncate(String value, int maxLen) {
    return value.length() <= maxLen ? value : value.substring(0, maxLen);
  }
}
