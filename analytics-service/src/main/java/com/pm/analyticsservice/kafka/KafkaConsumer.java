package com.pm.analyticsservice.kafka;

import com.google.protobuf.InvalidProtocolBufferException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import patient.events.PatientEvent;

@Service
public class KafkaConsumer {

  static final String DLT_TOPIC = "patient.DLT";

  private static final Logger log = LoggerFactory.getLogger(
      KafkaConsumer.class);

  private final KafkaTemplate<String, byte[]> kafkaTemplate;

  public KafkaConsumer(KafkaTemplate<String, byte[]> kafkaTemplate) {
    this.kafkaTemplate = kafkaTemplate;
  }

  @KafkaListener(topics = "patient", groupId = "analytics-service")
  public void consumeEvent(byte[] event) {
    try {
      PatientEvent patientEvent = PatientEvent.parseFrom(event);
      String eventType = patientEvent.getEventType();

      switch (eventType) {
        case "PATIENT_CREATED", "PATIENT_UPDATED", "PATIENT_DELETED" ->
            log.info("Processed Patient Event: [PatientId={},EventType={}]",
                patientEvent.getPatientId(), eventType);
        default -> {
          log.warn("Unknown Patient Event type '{}' for patientId={}; routing to {}",
              eventType, patientEvent.getPatientId(), DLT_TOPIC);
          sendToDlt(patientEvent.getPatientId(), event);
        }
      }
    } catch (InvalidProtocolBufferException e) {
      log.error("Error deserializing event; routing to {}: {}", DLT_TOPIC, e.getMessage());
      sendToDlt(null, event);
    }
  }

  private void sendToDlt(String key, byte[] payload) {
    try {
      kafkaTemplate.send(DLT_TOPIC, key, payload)
          .whenComplete((result, ex) -> {
            if (ex != null) {
              log.error("Failed to publish message to {}: {}", DLT_TOPIC, ex.getMessage(), ex);
            }
          });
    } catch (Exception ex) {
      log.error("Failed to publish message to {}: {}", DLT_TOPIC, ex.getMessage(), ex);
    }
  }
}
