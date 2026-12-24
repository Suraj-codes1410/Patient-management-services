package com.pm.patientservice.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pm.patientservice.exception.PatientNotFoundException;
import com.pm.patientservice.grpc.BillingServiceGrpcClient;
import com.pm.patientservice.kafka.KafkaProducer;
import com.pm.patientservice.repository.PatientRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PatientServiceTest {

  @Mock
  private PatientRepository patientRepository;

  @Mock
  private BillingServiceGrpcClient billingServiceGrpcClient;

  @Mock
  private KafkaProducer kafkaProducer;

  @InjectMocks
  private PatientService patientService;

  @Test
  void deletePatientThrowsNotFoundWhenIdDoesNotExist() {
    UUID id = UUID.randomUUID();
    when(patientRepository.existsById(id)).thenReturn(false);

    assertThatThrownBy(() -> patientService.deletePatient(id))
        .isInstanceOf(PatientNotFoundException.class);

    verify(patientRepository, never()).deleteById(id);
  }
}
