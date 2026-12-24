package com.pm.authservice.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pm.authservice.config.SecurityConfig;
import com.pm.authservice.service.AuthService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(AuthController.class)
@Import(SecurityConfig.class)
class AuthControllerTest {

  @Autowired
  private MockMvc mockMvc;

  @MockitoBean
  private AuthService authService;

  @Test
  void loginReturnsBadRequestWhenEmailIsInvalid() throws Exception {
    mockMvc.perform(post("/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"email": "not-an-email", "password": "password123"}
                """))
        .andExpect(status().isBadRequest());
  }

  @Test
  void loginReturnsBadRequestWhenPasswordIsMissing() throws Exception {
    mockMvc.perform(post("/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"email": "testuser@test.com"}
                """))
        .andExpect(status().isBadRequest());
  }

  @Test
  void loginReturnsBadRequestWhenPasswordIsTooShort() throws Exception {
    mockMvc.perform(post("/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"email": "testuser@test.com", "password": "123"}
                """))
        .andExpect(status().isBadRequest());
  }

  @Test
  void loginReturnsTokenWhenCredentialsAreValid() throws Exception {
    when(authService.authenticate(any())).thenReturn(Optional.of("signed-jwt"));

    mockMvc.perform(post("/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"email": "testuser@test.com", "password": "password123"}
                """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.token").value("signed-jwt"));
  }

  @Test
  void validateReturnsUnauthorizedWhenHeaderIsMissing() throws Exception {
    mockMvc.perform(get("/validate"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void validateReturnsUnauthorizedWhenHeaderIsNotBearer() throws Exception {
    mockMvc.perform(get("/validate")
            .header(HttpHeaders.AUTHORIZATION, "Basic abc"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void validateReturnsOkWithClaimHeadersWhenTokenIsValid() throws Exception {
    Claims claims = Jwts.claims()
        .subject("testuser@test.com")
        .add("role", "ADMIN")
        .build();
    when(authService.validateToken("good-token")).thenReturn(Optional.of(claims));

    mockMvc.perform(get("/validate")
            .header(HttpHeaders.AUTHORIZATION, "Bearer good-token"))
        .andExpect(status().isOk())
        .andExpect(header().string("X-User-Email", "testuser@test.com"))
        .andExpect(header().string("X-User-Role", "ADMIN"));
  }
}
