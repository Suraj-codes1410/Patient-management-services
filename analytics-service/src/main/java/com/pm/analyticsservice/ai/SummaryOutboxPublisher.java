package com.pm.analyticsservice.ai;

import com.pm.analyticsservice.domain.OutboxEvent;
import com.pm.analyticsservice.domain.OutboxEventRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnProperty(name = "ai.worker.enabled", havingValue = "true", matchIfMissing = true)
public class SummaryOutboxPublisher {

  private static final Logger log = LoggerFactory.getLogger(SummaryOutboxPublisher.class);
  private static final int BATCH_SIZE = 10;

  private final OutboxEventRepository outboxRepository;
  private final KafkaTemplate<String, byte[]> kafkaTemplate;

  public SummaryOutboxPublisher(
      OutboxEventRepository outboxRepository,
      KafkaTemplate<String, byte[]> kafkaTemplate) {
    this.outboxRepository = outboxRepository;
    this.kafkaTemplate = kafkaTemplate;
  }

  @Scheduled(fixedDelayString = "${ai.outbox.interval-ms:1000}")
  @Transactional
  public void publishPending() {
    List<OutboxEvent> batch = outboxRepository.findNextPendingBatch(BATCH_SIZE);
    for (OutboxEvent event : batch) {
      try {
        kafkaTemplate.send(
                event.getTopic(),
                event.getAggregateId().toString(),
                event.getPayloadJson().getBytes(StandardCharsets.UTF_8))
            .get(10, TimeUnit.SECONDS);
        event.markSent(Instant.now());
      } catch (Exception ex) {
        event.markRetry();
        log.warn("Outbox publish failed for event {} (retry {}): {}",
            event.getId(), event.getRetryCount(), ex.getMessage());
      }
    }
  }
}
