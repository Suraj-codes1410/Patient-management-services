package com.pm.patientservice.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pm.patientservice.dto.PatientResponseDTO;
import com.pm.patientservice.exception.EmailAlreadyExistsException;
import com.pm.patientservice.exception.GlobalExceptionHandler;
import com.pm.patientservice.exception.PatientNotFoundException;
import com.pm.patientservice.service.PatientService;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(PatientController.class)
@Import(GlobalExceptionHandler.class)
class PatientControllerTest {

  private static final UUID PATIENT_ID = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");

  @Autowired
  private MockMvc mockMvc;

  @MockitoBean
  private PatientService patientService;

  @Test
  void createPatientReturnsCreatedForValidRequest() throws Exception {
    PatientResponseDTO response = new PatientResponseDTO();
    response.setId(PATIENT_ID.toString());
    response.setName("John Doe");
    response.setEmail("john.doe@example.com");
    response.setAddress("123 Main St");
    response.setDateOfBirth("1995-09-09");
    when(patientService.createPatient(any())).thenReturn(response);

    mockMvc.perform(post("/patients")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {
                  "name": "John Doe",
                  "email": "john.doe@example.com",
                  "address": "123 Main St",
                  "dateOfBirth": "1995-09-09",
                  "registeredDate": "2024-11-28"
                }
                """))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").value(PATIENT_ID.toString()));
  }

  @Test
  void createPatientRejectsInvalidDateOfBirthFormat() throws Exception {
    mockMvc.perform(post("/patients")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {
                  "name": "John Doe",
                  "email": "john.doe@example.com",
                  "address": "123 Main St",
                  "dateOfBirth": "15-06-1985",
                  "registeredDate": "2024-11-28"
                }
                """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.dateOfBirth").exists());
  }

  @Test
  void createPatientRejectsInvalidRegisteredDateFormat() throws Exception {
    mockMvc.perform(post("/patients")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {
                  "name": "John Doe",
                  "email": "john.doe@example.com",
                  "address": "123 Main St",
                  "dateOfBirth": "1995-09-09",
                  "registeredDate": "not-a-date"
                }
                """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.registeredDate").exists());
  }

  @Test
  void createPatientReturnsBadRequestOnImpossibleCalendarDate() throws Exception {
    when(patientService.createPatient(any()))
        .thenAnswer(inv -> {
          LocalDate.parse("2024-02-30");
          return null;
        });

    mockMvc.perform(post("/patients")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {
                  "name": "John Doe",
                  "email": "john.doe@example.com",
                  "address": "123 Main St",
                  "dateOfBirth": "2024-02-30",
                  "registeredDate": "2024-11-28"
                }
                """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").exists());
  }

  @Test
  void createPatientRejectsAddressOver255Characters() throws Exception {
    String longAddress = "a".repeat(256);

    mockMvc.perform(post("/patients")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {
                  "name": "John Doe",
                  "email": "john.doe@example.com",
                  "address": "%s",
                  "dateOfBirth": "1995-09-09",
                  "registeredDate": "2024-11-28"
                }
                """.formatted(longAddress)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.address").exists());
  }

  @Test
  void createPatientRejectsEmailOver255Characters() throws Exception {
    String longEmail = "a".repeat(50) + "@" + "b.".repeat(105) + "com";

    mockMvc.perform(post("/patients")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {
                  "name": "John Doe",
                  "email": "%s",
                  "address": "123 Main St",
                  "dateOfBirth": "1995-09-09",
                  "registeredDate": "2024-11-28"
                }
                """.formatted(longEmail)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.email").exists());
  }

  @Test
  void createPatientReturnsConflictWhenEmailAlreadyExists() throws Exception {
    when(patientService.createPatient(any()))
        .thenThrow(new EmailAlreadyExistsException("duplicate"));

    mockMvc.perform(post("/patients")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {
                  "name": "John Doe",
                  "email": "john.doe@example.com",
                  "address": "123 Main St",
                  "dateOfBirth": "1995-09-09",
                  "registeredDate": "2024-11-28"
                }
                """))
        .andExpect(status().isConflict());
  }

  @Test
  void updatePatientReturnsOkWithoutRegisteredDate() throws Exception {
    PatientResponseDTO response = new PatientResponseDTO();
    response.setId(PATIENT_ID.toString());
    when(patientService.updatePatient(eq(PATIENT_ID), any())).thenReturn(response);

    mockMvc.perform(put("/patients/{id}", PATIENT_ID)
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {
                  "name": "John Doe Updated",
                  "email": "john.doe@example.com",
                  "address": "123 Main St",
                  "dateOfBirth": "1995-09-09"
                }
                """))
        .andExpect(status().isOk());
  }

  @Test
  void updatePatientReturnsNotFoundWhenMissing() throws Exception {
    when(patientService.updatePatient(eq(PATIENT_ID), any()))
        .thenThrow(new PatientNotFoundException("missing"));

    mockMvc.perform(put("/patients/{id}", PATIENT_ID)
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {
                  "name": "John Doe Updated",
                  "email": "john.doe@example.com",
                  "address": "123 Main St",
                  "dateOfBirth": "1995-09-09"
                }
                """))
        .andExpect(status().isNotFound());
  }

  @Test
  void deletePatientReturnsForbiddenWithoutAdminRole() throws Exception {
    mockMvc.perform(delete("/patients/{id}", PATIENT_ID))
        .andExpect(status().isForbidden());

    mockMvc.perform(delete("/patients/{id}", PATIENT_ID)
            .header("X-User-Role", "USER"))
        .andExpect(status().isForbidden());
  }

  @Test
  void deletePatientReturnsNoContentForAdminRole() throws Exception {
    mockMvc.perform(delete("/patients/{id}", PATIENT_ID)
            .header("X-User-Role", "ADMIN"))
        .andExpect(status().isNoContent());
  }

  @Test
  void deletePatientReturnsNotFoundWhenMissing() throws Exception {
    doThrow(new PatientNotFoundException("missing"))
        .when(patientService).deletePatient(PATIENT_ID);

    mockMvc.perform(delete("/patients/{id}", PATIENT_ID)
            .header("X-User-Role", "ADMIN"))
        .andExpect(status().isNotFound());
  }

  @Test
  void createPatientReturnsConflictOnUniqueConstraintRace() throws Exception {
    when(patientService.createPatient(any()))
        .thenThrow(new DataIntegrityViolationException("duplicate key"));

    mockMvc.perform(post("/patients")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {
                  "name": "John Doe",
                  "email": "john.doe@example.com",
                  "address": "123 Main St",
                  "dateOfBirth": "1995-09-09",
                  "registeredDate": "2024-11-28"
                }
                """))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.message").exists());
  }

  @Test
  void getPatientsReturnsJsonArray() throws Exception {
    PatientResponseDTO dto = new PatientResponseDTO();
    dto.setId(PATIENT_ID.toString());
    dto.setName("John Doe");
    when(patientService.getPatients(0, 20)).thenReturn(List.of(dto));

    mockMvc.perform(get("/patients"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value(PATIENT_ID.toString()));
  }

  @Test
  void getPatientsForwardsPaginationParams() throws Exception {
    when(patientService.getPatients(2, 5)).thenReturn(List.of());

    mockMvc.perform(get("/patients").param("page", "2").param("size", "5"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").isArray());
  }
}
