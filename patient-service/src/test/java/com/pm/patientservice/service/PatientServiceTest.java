package com.pm.patientservice.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import billing.BillingResponse;
import com.pm.patientservice.dto.PatientRequestDTO;
import com.pm.patientservice.dto.PatientResponseDTO;
import com.pm.patientservice.exception.EmailAlreadyExistsException;
import com.pm.patientservice.exception.PatientNotFoundException;
import com.pm.patientservice.grpc.BillingServiceGrpcClient;
import com.pm.patientservice.kafka.KafkaProducer;
import com.pm.patientservice.model.Patient;
import com.pm.patientservice.repository.PatientRepository;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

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
  void getPatientsClampsPaginationBoundsAndSortsByName() {
    Patient patient = savedPatient(UUID.randomUUID(), "Alice");
    when(patientRepository.findAll(any(Pageable.class)))
        .thenReturn(new PageImpl<>(List.of(patient)));

    List<PatientResponseDTO> result = patientService.getPatients(-3, 500);

    ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
    verify(patientRepository).findAll(captor.capture());
    assertThat(captor.getValue().getPageNumber()).isEqualTo(0);
    assertThat(captor.getValue().getPageSize()).isEqualTo(100);
    assertThat(captor.getValue().getSort().getOrderFor("name").getDirection())
        .isEqualTo(Sort.Direction.ASC);
    assertThat(result).hasSize(1);
    assertThat(result.get(0).getName()).isEqualTo("Alice");
  }

  @Test
  void createPatientSavesCallsBillingAndPublishesEvent() {
    UUID id = UUID.randomUUID();
    PatientRequestDTO request = sampleRequest("john.doe@example.com");
    Patient saved = savedPatient(id, "John Doe");
    when(patientRepository.existsByEmail("john.doe@example.com")).thenReturn(false);
    when(patientRepository.save(any(Patient.class))).thenReturn(saved);
    when(billingServiceGrpcClient.createBillingAccount(id.toString(), "John Doe", "john.doe@example.com"))
        .thenReturn(BillingResponse.newBuilder().setAccountId("acct-42").setStatus("ACTIVE").build());

    PatientResponseDTO response = patientService.createPatient(request);

    assertThat(response.getId()).isEqualTo(id.toString());
    assertThat(response.getBillingAccountId()).isEqualTo("acct-42");
    verify(billingServiceGrpcClient)
        .createBillingAccount(id.toString(), "John Doe", "john.doe@example.com");
    verify(kafkaProducer).sendEvent(saved, "PATIENT_CREATED");
  }

  @Test
  void createPatientThrowsWithReadableMessageWhenEmailExists() {
    PatientRequestDTO request = sampleRequest("dup@example.com");
    when(patientRepository.existsByEmail("dup@example.com")).thenReturn(true);

    assertThatThrownBy(() -> patientService.createPatient(request))
        .isInstanceOf(EmailAlreadyExistsException.class)
        .hasMessageContaining("already exists: dup@example.com");

    verify(patientRepository, never()).save(any());
    verify(billingServiceGrpcClient, never()).createBillingAccount(any(), any(), any());
    verify(kafkaProducer, never()).sendEvent(any(), any());
  }

  @Test
  void createPatientDoesNotPublishKafkaEventWhenBillingFails() {
    UUID id = UUID.randomUUID();
    PatientRequestDTO request = sampleRequest("john.doe@example.com");
    Patient saved = savedPatient(id, "John Doe");
    when(patientRepository.existsByEmail("john.doe@example.com")).thenReturn(false);
    when(patientRepository.save(any(Patient.class))).thenReturn(saved);
    doThrow(new RuntimeException("billing down"))
        .when(billingServiceGrpcClient).createBillingAccount(any(), any(), any());

    assertThatThrownBy(() -> patientService.createPatient(request))
        .isInstanceOf(RuntimeException.class)
        .hasMessageContaining("billing down");

    verify(kafkaProducer, never()).sendEvent(any(), any());
  }

  @Test
  void updatePatientThrowsNotFoundWhenIdMissing() {
    UUID id = UUID.randomUUID();
    when(patientRepository.findById(id)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> patientService.updatePatient(id, sampleRequest("a@b.com")))
        .isInstanceOf(PatientNotFoundException.class);
  }

  @Test
  void updatePatientThrowsWhenEmailBelongsToAnotherPatient() {
    UUID id = UUID.randomUUID();
    Patient existing = savedPatient(id, "Old Name");
    when(patientRepository.findById(id)).thenReturn(Optional.of(existing));
    when(patientRepository.existsByEmailAndIdNot("taken@example.com", id)).thenReturn(true);

    assertThatThrownBy(() -> patientService.updatePatient(id, sampleRequest("taken@example.com")))
        .isInstanceOf(EmailAlreadyExistsException.class)
        .hasMessageContaining("already exists: taken@example.com");
  }

  @Test
  void updatePatientUpdatesFieldsAndPreservesRegisteredDate() {
    UUID id = UUID.randomUUID();
    Patient existing = savedPatient(id, "Old Name");
    LocalDate originalRegistered = LocalDate.of(2022, 5, 10);
    existing.setRegisteredDate(originalRegistered);
    when(patientRepository.findById(id)).thenReturn(Optional.of(existing));
    when(patientRepository.existsByEmailAndIdNot("new@example.com", id)).thenReturn(false);
    when(patientRepository.save(existing)).thenReturn(existing);

    PatientRequestDTO request = sampleRequest("new@example.com");
    request.setName("New Name");
    request.setRegisteredDate(null);

    PatientResponseDTO response = patientService.updatePatient(id, request);

    assertThat(response.getName()).isEqualTo("New Name");
    assertThat(response.getEmail()).isEqualTo("new@example.com");
    assertThat(existing.getRegisteredDate()).isEqualTo(originalRegistered);
    verify(kafkaProducer).sendEvent(existing, "PATIENT_UPDATED");
  }

  @Test
  void deletePatientDeletesWhenIdExists() {
    UUID id = UUID.randomUUID();
    Patient existing = savedPatient(id, "John Doe");
    when(patientRepository.findById(id)).thenReturn(Optional.of(existing));

    patientService.deletePatient(id);

    verify(patientRepository).delete(existing);
    verify(kafkaProducer).sendEvent(existing, "PATIENT_DELETED");
  }

  @Test
  void deletePatientThrowsNotFoundWhenIdDoesNotExist() {
    UUID id = UUID.randomUUID();
    when(patientRepository.findById(id)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> patientService.deletePatient(id))
        .isInstanceOf(PatientNotFoundException.class);

    verify(patientRepository, never()).delete(any());
    verify(kafkaProducer, never()).sendEvent(any(), any());
  }

  private PatientRequestDTO sampleRequest(String email) {
    PatientRequestDTO dto = new PatientRequestDTO();
    dto.setName("John Doe");
    dto.setEmail(email);
    dto.setAddress("123 Main St");
    dto.setDateOfBirth("1995-09-09");
    dto.setRegisteredDate("2024-11-28");
    return dto;
  }

  private Patient savedPatient(UUID id, String name) {
    Patient patient = new Patient();
    patient.setId(id);
    patient.setName(name);
    patient.setEmail("john.doe@example.com");
    patient.setAddress("123 Main St");
    patient.setDateOfBirth(LocalDate.of(1995, 9, 9));
    patient.setRegisteredDate(LocalDate.of(2024, 11, 28));
    return patient;
  }
}
