package com.pm.analyticsservice.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

@Component
public class SummaryKafkaConsumer {

  private static final Logger log = LoggerFactory.getLogger(SummaryKafkaConsumer.class);

  private final SummaryJobProcessor processor;
  private final ObjectMapper objectMapper;

  public SummaryKafkaConsumer(SummaryJobProcessor processor, ObjectMapper objectMapper) {
    this.processor = processor;
    this.objectMapper = objectMapper;
  }

  @KafkaListener(
      topics = KafkaListenerConfig.AI_REQUESTS_TOPIC,
      groupId = "analytics-ai-worker",
      containerFactory = "aiKafkaListenerContainerFactory")
  public void consume(byte[] payload, Acknowledgment ack) {
    try {
      String json = new String(payload, StandardCharsets.UTF_8);
      JsonNode node = objectMapper.readTree(json);
      UUID jobId = UUID.fromString(node.path("jobId").asText());
      processor.process(jobId);
    } catch (Exception ex) {
      log.error("Skipping malformed ai.requests message: {}", ex.getMessage());
    } finally {
      ack.acknowledge();
    }
  }
}
