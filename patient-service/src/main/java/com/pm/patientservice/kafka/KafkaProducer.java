package com.pm.patientservice.kafka;
import com.pm.patientservice.model.Patient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import patient.events.PatientEvent;

@Service
public class KafkaProducer {

  private static final Logger log = LoggerFactory.getLogger(
      KafkaProducer.class);
  private final KafkaTemplate<String, byte[]> kafkaTemplate;

  public KafkaProducer(KafkaTemplate<String, byte[]> kafkaTemplate) {
    this.kafkaTemplate = kafkaTemplate;
  }

  public void sendEvent(Patient patient, String eventType) {
    String patientId = patient.getId().toString();
    PatientEvent event = PatientEvent.newBuilder()
        .setPatientId(patientId)
        .setName(patient.getName() == null ? "" : patient.getName())
        .setEmail(patient.getEmail() == null ? "" : patient.getEmail())
        .setEventType(eventType)
        .build();

    try {
      kafkaTemplate.send("patient", patientId, event.toByteArray())
          .whenComplete((result, ex) -> {
            if (ex != null) {
              log.error("Error sending {} event for patientId={}: {}",
                  eventType, patientId, ex.getMessage(), ex);
            }
          });
    } catch (Exception e) {
      log.error("Error sending {} event for patientId={}: {}",
          eventType, patientId, e.getMessage(), e);
    }
  }
}
