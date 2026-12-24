package com.pm.analyticsservice.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import patient.events.PatientEvent;

@ExtendWith(MockitoExtension.class)
class KafkaConsumerTest {

  @Mock
  private KafkaTemplate<String, byte[]> kafkaTemplate;

  private KafkaConsumer kafkaConsumer;
  private ListAppender<ILoggingEvent> logAppender;
  private Logger consumerLogger;

  @BeforeEach
  void setUp() {
    kafkaConsumer = new KafkaConsumer(kafkaTemplate);
    consumerLogger = (Logger) LoggerFactory.getLogger(KafkaConsumer.class);
    logAppender = new ListAppender<>();
    logAppender.start();
    consumerLogger.addAppender(logAppender);
  }

  @AfterEach
  void tearDown() {
    consumerLogger.detachAppender(logAppender);
  }

  @Test
  void consumeEventProcessesKnownEventTypesWithoutLoggingPii() {
    for (String eventType : new String[] {"PATIENT_CREATED", "PATIENT_UPDATED", "PATIENT_DELETED"}) {
      PatientEvent event = PatientEvent.newBuilder()
          .setPatientId("p-123")
          .setName("John Doe")
          .setEmail("john.doe@example.com")
          .setEventType(eventType)
          .build();

      assertThatCode(() -> kafkaConsumer.consumeEvent(event.toByteArray()))
          .doesNotThrowAnyException();
    }

    assertThat(logAppender.list)
        .anyMatch(entry -> entry.getFormattedMessage().contains("PATIENT_CREATED"))
        .anyMatch(entry -> entry.getFormattedMessage().contains("PATIENT_UPDATED"))
        .anyMatch(entry -> entry.getFormattedMessage().contains("PATIENT_DELETED"))
        .noneMatch(entry -> entry.getFormattedMessage().contains("John Doe")
            || entry.getFormattedMessage().contains("john.doe@example.com"));
    verifyNoInteractions(kafkaTemplate);
  }

  @Test
  void consumeEventRoutesUnknownEventTypeToDlt() {
    PatientEvent event = PatientEvent.newBuilder()
        .setPatientId("p-456")
        .setEventType("PATIENT_UNKNOWN")
        .build();
    when(kafkaTemplate.send(eq(KafkaConsumer.DLT_TOPIC), eq("p-456"), any(byte[].class)))
        .thenReturn(CompletableFuture.completedFuture(null));

    kafkaConsumer.consumeEvent(event.toByteArray());

    verify(kafkaTemplate).send(eq(KafkaConsumer.DLT_TOPIC), eq("p-456"), any(byte[].class));
  }

  @Test
  void consumeEventRoutesMalformedBytesToDlt() {
    byte[] corrupted = new byte[] {0x0a, (byte) 0xff, (byte) 0xff, 0x01};
    when(kafkaTemplate.send(eq(KafkaConsumer.DLT_TOPIC), isNull(), eq(corrupted)))
        .thenReturn(CompletableFuture.completedFuture(null));

    assertThatCode(() -> kafkaConsumer.consumeEvent(corrupted))
        .doesNotThrowAnyException();

    verify(kafkaTemplate).send(eq(KafkaConsumer.DLT_TOPIC), isNull(), eq(corrupted));
    assertThat(logAppender.list)
        .anyMatch(entry -> entry.getFormattedMessage().contains("Error deserializing event"));
  }
}
