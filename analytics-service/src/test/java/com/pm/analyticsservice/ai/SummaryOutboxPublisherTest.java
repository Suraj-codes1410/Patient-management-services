package com.pm.analyticsservice.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pm.analyticsservice.domain.OutboxEvent;
import com.pm.analyticsservice.domain.OutboxEventRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

@ExtendWith(MockitoExtension.class)
class SummaryOutboxPublisherTest {

  @Mock
  private OutboxEventRepository outboxRepository;

  @Mock
  private KafkaTemplate<String, byte[]> kafkaTemplate;

  @Test
  void publishesDltOutboxEventToDltTopicWithJobIdKeyAndMarksSentOnlyAfterAck() {
    UUID jobId = UUID.randomUUID();
    String payload = "{\"jobId\":\"" + jobId + "\",\"reason\":\"read timed out\"}";
    OutboxEvent event = new OutboxEvent(
        UUID.randomUUID(), jobId, KafkaListenerConfig.AI_DLT_TOPIC, payload, Instant.now());

    AtomicReference<String> statusDuringBrokerAck = new AtomicReference<>();
    CompletableFuture<SendResult<String, byte[]>> ackFuture = new CompletableFuture<>() {
      @Override
      public SendResult<String, byte[]> get(long timeout, TimeUnit unit) {
        statusDuringBrokerAck.set(event.getStatus());
        return null;
      }
    };

    when(outboxRepository.findNextPendingBatch(10)).thenReturn(List.of(event));
    when(kafkaTemplate.send(
            eq(KafkaListenerConfig.AI_DLT_TOPIC),
            eq(jobId.toString()),
            eq(payload.getBytes(StandardCharsets.UTF_8))))
        .thenReturn(ackFuture);

    SummaryOutboxPublisher publisher = new SummaryOutboxPublisher(outboxRepository, kafkaTemplate);
    publisher.publishPending();

    verify(kafkaTemplate).send(
        eq(KafkaListenerConfig.AI_DLT_TOPIC),
        eq(jobId.toString()),
        eq(payload.getBytes(StandardCharsets.UTF_8)));
    verify(kafkaTemplate, never()).send(
        eq(KafkaListenerConfig.AI_REQUESTS_TOPIC), anyString(), any(byte[].class));

    assertThat(statusDuringBrokerAck.get()).isEqualTo("PENDING");
    assertThat(event.getStatus()).isEqualTo("SENT");
    assertThat(event.getSentAt()).isNotNull();
    assertThat(event.getRetryCount()).isZero();
  }

  @Test
  void leavesEventPendingAndIncrementsRetryWhenBrokerAckFails() {
    UUID jobId = UUID.randomUUID();
    String payload = "{\"jobId\":\"" + jobId + "\",\"reason\":\"read timed out\"}";
    OutboxEvent event = new OutboxEvent(
        UUID.randomUUID(), jobId, KafkaListenerConfig.AI_DLT_TOPIC, payload, Instant.now());

    CompletableFuture<SendResult<String, byte[]>> failedFuture = new CompletableFuture<>();
    failedFuture.completeExceptionally(new ExecutionException(new RuntimeException("broker down")));

    when(outboxRepository.findNextPendingBatch(10)).thenReturn(List.of(event));
    when(kafkaTemplate.send(
            eq(KafkaListenerConfig.AI_DLT_TOPIC),
            eq(jobId.toString()),
            eq(payload.getBytes(StandardCharsets.UTF_8))))
        .thenReturn(failedFuture);

    SummaryOutboxPublisher publisher = new SummaryOutboxPublisher(outboxRepository, kafkaTemplate);
    publisher.publishPending();

    assertThat(event.getStatus()).isEqualTo("PENDING");
    assertThat(event.getSentAt()).isNull();
    assertThat(event.getRetryCount()).isEqualTo(1);
  }
}
