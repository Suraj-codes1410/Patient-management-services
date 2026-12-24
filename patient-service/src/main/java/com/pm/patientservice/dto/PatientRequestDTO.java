package com.pm.patientservice.dto;

import com.pm.patientservice.dto.validators.CreatePatientValidationGroup;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public class PatientRequestDTO {

  private static final String ISO_DATE_PATTERN = "^\\d{4}-\\d{2}-\\d{2}$";

  @NotBlank(message = "Name is required")
  @Size(max = 100, message = "Name cannot exceed 100 characters")
  private String name;

  @NotBlank(message = "Email is required")
  @Email(message = "Email should be valid")
  @Size(max = 255, message = "Email cannot exceed 255 characters")
  private String email;

  @NotBlank(message = "Address is required")
  @Size(max = 255, message = "Address cannot exceed 255 characters")
  private String address;

  @NotBlank(message = "Date of birth is required")
  @Pattern(regexp = ISO_DATE_PATTERN, message = "Date of birth must be in YYYY-MM-DD format")
  private String dateOfBirth;

  @NotBlank(groups = CreatePatientValidationGroup.class, message =
      "Registered date is required")
  @Pattern(
      groups = {jakarta.validation.groups.Default.class, CreatePatientValidationGroup.class},
      regexp = ISO_DATE_PATTERN,
      message = "Registered date must be in YYYY-MM-DD format")
  private String registeredDate;

  public @NotBlank(message = "Name is required") @Size(max = 100, message = "Name cannot exceed 100 characters") String getName() {
    return name;
  }

  public void setName(
      @NotBlank(message = "Name is required") @Size(max = 100, message = "Name cannot exceed 100 characters") String name) {
    this.name = name;
  }

  public @NotBlank(message = "Email is required") @Email(message = "Email should be valid") String getEmail() {
    return email;
  }

  public void setEmail(
      @NotBlank(message = "Email is required") @Email(message = "Email should be valid") String email) {
    this.email = email;
  }

  public @NotBlank(message = "Address is required") String getAddress() {
    return address;
  }

  public void setAddress(
      @NotBlank(message = "Address is required") String address) {
    this.address = address;
  }

  public @NotBlank(message = "Date of birth is required") String getDateOfBirth() {
    return dateOfBirth;
  }

  public void setDateOfBirth(
      @NotBlank(message = "Date of birth is required") String dateOfBirth) {
    this.dateOfBirth = dateOfBirth;
  }

  public String getRegisteredDate() {
    return registeredDate;
  }

  public void setRegisteredDate(String registeredDate) {
    this.registeredDate = registeredDate;
  }

}
