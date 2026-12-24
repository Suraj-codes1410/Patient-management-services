package com.pm.analyticsservice.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import patient.events.PatientEvent;

class KafkaConsumerTest {

  private KafkaConsumer kafkaConsumer;
  private ListAppender<ILoggingEvent> logAppender;
  private Logger consumerLogger;

  @BeforeEach
  void setUp() {
    kafkaConsumer = new KafkaConsumer();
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
  void consumeEventParsesValidPatientEvent() {
    PatientEvent event = PatientEvent.newBuilder()
        .setPatientId("p-123")
        .setName("John Doe")
        .setEmail("john.doe@example.com")
        .setEventType("PATIENT_CREATED")
        .build();

    assertThatCode(() -> kafkaConsumer.consumeEvent(event.toByteArray()))
        .doesNotThrowAnyException();

    assertThat(logAppender.list)
        .anyMatch(entry -> entry.getFormattedMessage().contains("p-123")
            && entry.getFormattedMessage().contains("PATIENT_CREATED"))
        .noneMatch(entry -> entry.getFormattedMessage().contains("John Doe")
            || entry.getFormattedMessage().contains("john.doe@example.com"));
  }

  @Test
  void consumeEventLogsErrorOnMalformedProtobufBytes() {
    byte[] corrupted = new byte[] {0x0a, (byte) 0xff, (byte) 0xff, 0x01};

    assertThatCode(() -> kafkaConsumer.consumeEvent(corrupted))
        .doesNotThrowAnyException();

    assertThat(logAppender.list)
        .anyMatch(entry -> entry.getFormattedMessage().contains("Error deserializing event"));
  }
}
