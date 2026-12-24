package com.pm.billingservice.grpc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import billing.BillingRequest;
import billing.BillingResponse;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.pm.billingservice.model.BillingAccount;
import com.pm.billingservice.repository.BillingAccountRepository;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

@ExtendWith(MockitoExtension.class)
class BillingGrpcServiceTest {

  @Mock
  private BillingAccountRepository repository;

  private BillingGrpcService service;
  private ListAppender<ILoggingEvent> logAppender;
  private Logger serviceLogger;

  @BeforeEach
  void setUp() {
    service = new BillingGrpcService(repository);
    serviceLogger = (Logger) LoggerFactory.getLogger(BillingGrpcService.class);
    logAppender = new ListAppender<>();
    logAppender.start();
    serviceLogger.addAppender(logAppender);
  }

  @AfterEach
  void tearDown() {
    serviceLogger.detachAppender(logAppender);
  }

  @Test
  void createBillingAccountPersistsDistinctAccountsWithoutLoggingPii() {
    when(repository.findByPatientId(any())).thenReturn(Optional.empty());
    when(repository.save(any(BillingAccount.class))).thenAnswer(inv -> {
      BillingAccount account = inv.getArgument(0);
      account.setId(UUID.randomUUID());
      return account;
    });

    BillingResponse first = invoke("p-1", "Jane Secret", "jane.secret@example.com");
    BillingResponse second = invoke("p-2", "John Secret", "john.secret@example.com");

    assertThat(first.getAccountId()).isNotEqualTo(second.getAccountId());
    assertThat(first.getStatus()).isEqualTo("ACTIVE");
    assertThat(logAppender.list)
        .anyMatch(entry -> entry.getFormattedMessage().contains("p-1"))
        .noneMatch(entry -> entry.getFormattedMessage().contains("Jane Secret")
            || entry.getFormattedMessage().contains("jane.secret@example.com"));
  }

  @Test
  void createBillingAccountIsIdempotentForSamePatientId() {
    UUID existingId = UUID.randomUUID();
    BillingAccount existing = new BillingAccount("p-1", "ACTIVE");
    existing.setId(existingId);
    when(repository.findByPatientId("p-1")).thenReturn(Optional.of(existing));

    BillingResponse response = invoke("p-1", "Jane", "jane@example.com");

    assertThat(response.getAccountId()).isEqualTo(existingId.toString());
    assertThat(response.getStatus()).isEqualTo("ACTIVE");
  }

  @Test
  void createBillingAccountRejectsBlankPatientId() {
    AtomicReference<Throwable> error = new AtomicReference<>();
    BillingRequest request = BillingRequest.newBuilder().setPatientId("  ").build();

    service.createBillingAccount(request, new StreamObserver<>() {
      @Override
      public void onNext(BillingResponse value) {
        throw new AssertionError("Should not emit response");
      }

      @Override
      public void onError(Throwable t) {
        error.set(t);
      }

      @Override
      public void onCompleted() {
      }
    });

    assertThat(error.get())
        .isInstanceOf(StatusRuntimeException.class)
        .extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);
  }

  private BillingResponse invoke(String patientId, String name, String email) {
    List<BillingResponse> responses = new ArrayList<>();
    BillingRequest request = BillingRequest.newBuilder()
        .setPatientId(patientId)
        .setName(name)
        .setEmail(email)
        .build();

    service.createBillingAccount(request, new StreamObserver<>() {
      @Override
      public void onNext(BillingResponse value) {
        responses.add(value);
      }

      @Override
      public void onError(Throwable t) {
        throw new AssertionError(t);
      }

      @Override
      public void onCompleted() {
      }
    });
    assertThat(responses).hasSize(1);
    return responses.get(0);
  }
}
