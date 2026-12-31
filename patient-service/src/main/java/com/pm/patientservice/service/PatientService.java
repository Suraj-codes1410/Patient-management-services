package com.pm.patientservice.service;

import billing.BillingResponse;
import com.pm.patientservice.dto.PatientRequestDTO;
import com.pm.patientservice.dto.PatientResponseDTO;
import com.pm.patientservice.exception.EmailAlreadyExistsException;
import com.pm.patientservice.exception.PatientNotFoundException;
import com.pm.patientservice.grpc.BillingServiceGrpcClient;
import com.pm.patientservice.kafka.KafkaProducer;
import com.pm.patientservice.kafka.TraceHopEmitter;
import com.pm.patientservice.mapper.PatientMapper;
import com.pm.patientservice.model.Patient;
import com.pm.patientservice.repository.PatientRepository;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

@Service
public class PatientService {

  private final PatientRepository patientRepository;
  private final BillingServiceGrpcClient billingServiceGrpcClient;
  private final KafkaProducer kafkaProducer;
  private final TraceHopEmitter traceHopEmitter;

  public PatientService(PatientRepository patientRepository,
      BillingServiceGrpcClient billingServiceGrpcClient,
      KafkaProducer kafkaProducer) {
    this(patientRepository, billingServiceGrpcClient, kafkaProducer, null);
  }

  @Autowired
  public PatientService(PatientRepository patientRepository,
      BillingServiceGrpcClient billingServiceGrpcClient,
      KafkaProducer kafkaProducer,
      TraceHopEmitter traceHopEmitter) {
    this.patientRepository = patientRepository;
    this.billingServiceGrpcClient = billingServiceGrpcClient;
    this.kafkaProducer = kafkaProducer;
    this.traceHopEmitter = traceHopEmitter;
  }

  public List<PatientResponseDTO> getPatients(int page, int size) {
    int safePage = Math.max(page, 0);
    int safeSize = Math.min(Math.max(size, 1), 100);
    PageRequest pageRequest = PageRequest.of(
        safePage, safeSize, Sort.by("name").ascending());

    return patientRepository.findAll(pageRequest)
        .stream()
        .map(PatientMapper::toDTO)
        .toList();
  }

  public PatientResponseDTO createPatient(PatientRequestDTO patientRequestDTO) {
    if (patientRepository.existsByEmail(patientRequestDTO.getEmail())) {
      throw new EmailAlreadyExistsException(
          "A patient with this email already exists: "
              + patientRequestDTO.getEmail());
    }

    long startMs = System.currentTimeMillis();
    Patient newPatient = patientRepository.save(
        PatientMapper.toModel(patientRequestDTO));

    BillingResponse billingResponse = billingServiceGrpcClient.createBillingAccount(
        newPatient.getId().toString(),
        newPatient.getName(),
        newPatient.getEmail());

    if (billingResponse != null && !billingResponse.getAccountId().isBlank()) {
      newPatient.setBillingAccountId(billingResponse.getAccountId());
      newPatient = patientRepository.save(newPatient);
    }

    kafkaProducer.sendEvent(newPatient, "PATIENT_CREATED");
    if (traceHopEmitter != null) {
      traceHopEmitter.emit(newPatient.getId().toString(), "patient_created", "OK",
          System.currentTimeMillis() - startMs);
    }

    return PatientMapper.toDTO(newPatient);
  }

  public PatientResponseDTO updatePatient(UUID id,
      PatientRequestDTO patientRequestDTO) {

    Patient patient = patientRepository.findById(id).orElseThrow(
        () -> new PatientNotFoundException("Patient not found with ID: " + id));

    if (patientRepository.existsByEmailAndIdNot(patientRequestDTO.getEmail(),
        id)) {
      throw new EmailAlreadyExistsException(
          "A patient with this email already exists: "
              + patientRequestDTO.getEmail());
    }

    patient.setName(patientRequestDTO.getName());
    patient.setAddress(patientRequestDTO.getAddress());
    patient.setEmail(patientRequestDTO.getEmail());
    patient.setDateOfBirth(LocalDate.parse(patientRequestDTO.getDateOfBirth()));

    Patient updatedPatient = patientRepository.save(patient);
    kafkaProducer.sendEvent(updatedPatient, "PATIENT_UPDATED");
    return PatientMapper.toDTO(updatedPatient);
  }

  public void deletePatient(UUID id) {
    Patient patient = patientRepository.findById(id).orElseThrow(
        () -> new PatientNotFoundException("Patient not found with ID: " + id));
    patientRepository.delete(patient);
    kafkaProducer.sendEvent(patient, "PATIENT_DELETED");
  }
}
