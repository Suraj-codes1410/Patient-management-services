package com.pm.patientservice.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.pm.patientservice.model.Patient;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;

@ExtendWith(MockitoExtension.class)
class KafkaProducerTest {

  @Mock
  private KafkaTemplate<String, byte[]> kafkaTemplate;

  private KafkaProducer kafkaProducer;
  private ListAppender<ILoggingEvent> logAppender;
  private Logger producerLogger;

  @BeforeEach
  void setUp() {
    kafkaProducer = new KafkaProducer(kafkaTemplate);
    producerLogger = (Logger) LoggerFactory.getLogger(KafkaProducer.class);
    logAppender = new ListAppender<>();
    logAppender.start();
    producerLogger.addAppender(logAppender);
  }

  @AfterEach
  void tearDown() {
    producerLogger.detachAppender(logAppender);
  }

  @Test
  void sendEventUsesPatientIdAsKafkaKey() {
    UUID id = UUID.randomUUID();
    Patient patient = samplePatient(id);
    when(kafkaTemplate.send(eq("patient"), eq(id.toString()), any(byte[].class)))
        .thenReturn(CompletableFuture.completedFuture(null));

    kafkaProducer.sendEvent(patient, "PATIENT_CREATED");

    verify(kafkaTemplate).send(eq("patient"), eq(id.toString()), any(byte[].class));
  }

  @Test
  void sendEventLogsAsyncBrokerFailure() {
    UUID id = UUID.randomUUID();
    Patient patient = samplePatient(id);
    when(kafkaTemplate.send(eq("patient"), eq(id.toString()), any(byte[].class)))
        .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));

    kafkaProducer.sendEvent(patient, "PATIENT_CREATED");

    assertThat(logAppender.list)
        .anyMatch(event -> event.getFormattedMessage().contains("broker down"));
  }

  @Test
  void sendEventLogsSyncExceptionWithDetails() {
    UUID id = UUID.randomUUID();
    Patient patient = samplePatient(id);
    when(kafkaTemplate.send(eq("patient"), eq(id.toString()), any(byte[].class)))
        .thenThrow(new IllegalStateException("serialization error"));

    kafkaProducer.sendEvent(patient, "PATIENT_UPDATED");

    assertThat(logAppender.list)
        .anyMatch(event -> event.getFormattedMessage().contains("serialization error"));
  }

  private Patient samplePatient(UUID id) {
    Patient patient = new Patient();
    patient.setId(id);
    patient.setName("John Doe");
    patient.setEmail("john.doe@example.com");
    return patient;
  }
}
