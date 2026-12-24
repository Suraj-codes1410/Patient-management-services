package com.pm.billingservice.grpc;

import static org.assertj.core.api.Assertions.assertThat;

import billing.BillingRequest;
import billing.BillingResponse;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.grpc.stub.StreamObserver;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class BillingGrpcServiceTest {

  private BillingGrpcService service;
  private ListAppender<ILoggingEvent> logAppender;
  private Logger serviceLogger;

  @BeforeEach
  void setUp() {
    service = new BillingGrpcService();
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
  void createBillingAccountDoesNotLogPii() {
    List<BillingResponse> responses = new ArrayList<>();
    BillingRequest request = BillingRequest.newBuilder()
        .setPatientId("p-999")
        .setName("Jane Secret")
        .setEmail("jane.secret@example.com")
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
    assertThat(responses.get(0).getStatus()).isEqualTo("ACTIVE");
    assertThat(logAppender.list)
        .anyMatch(entry -> entry.getFormattedMessage().contains("p-999"))
        .noneMatch(entry -> entry.getFormattedMessage().contains("Jane Secret")
            || entry.getFormattedMessage().contains("jane.secret@example.com"));
  }
}
