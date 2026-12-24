package com.pm.patientservice.grpc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import billing.BillingRequest;
import billing.BillingResponse;
import billing.BillingServiceGrpc.BillingServiceImplBase;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class BillingServiceGrpcClientTest {

  private static Server server;
  private static final AtomicInteger delayMillis = new AtomicInteger(0);
  private static int port;

  @BeforeAll
  static void startStubGrpcServer() throws IOException {
    server = ServerBuilder.forPort(0)
        .addService(new BillingServiceImplBase() {
          @Override
          public void createBillingAccount(BillingRequest request,
              StreamObserver<BillingResponse> responseObserver) {
            int delay = delayMillis.get();
            if (delay > 0) {
              try {
                Thread.sleep(delay);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
            }
            responseObserver.onNext(BillingResponse.newBuilder()
                .setAccountId("acct-1")
                .setStatus("ACTIVE")
                .build());
            responseObserver.onCompleted();
          }
        })
        .build()
        .start();
    port = server.getPort();
  }

  @AfterAll
  static void stopStubGrpcServer() {
    server.shutdownNow();
  }

  @Test
  void createBillingAccountReturnsResponseWhenServerIsHealthy() {
    delayMillis.set(0);
    BillingServiceGrpcClient client = new BillingServiceGrpcClient("127.0.0.1", port, 1000);
    try {
      BillingResponse response = client.createBillingAccount(
          "patient-1", "John Doe", "john.doe@example.com");

      assertThat(response.getAccountId()).isEqualTo("acct-1");
      assertThat(response.getStatus()).isEqualTo("ACTIVE");
    } finally {
      client.shutdown();
    }
  }

  @Test
  void createBillingAccountThrowsDeadlineExceededWhenServerIsTooSlow() {
    delayMillis.set(400);
    BillingServiceGrpcClient client = new BillingServiceGrpcClient("127.0.0.1", port, 100);
    try {
      assertThatThrownBy(() -> client.createBillingAccount(
          "patient-1", "John Doe", "john.doe@example.com"))
          .isInstanceOf(StatusRuntimeException.class)
          .extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
          .isEqualTo(Status.Code.DEADLINE_EXCEEDED);
    } finally {
      delayMillis.set(0);
      client.shutdown();
    }
  }

  @Test
  void shutdownClosesManagedChannel() {
    delayMillis.set(0);
    BillingServiceGrpcClient client = new BillingServiceGrpcClient("127.0.0.1", port, 1000);
    client.shutdown();

    assertThatThrownBy(() -> client.createBillingAccount(
        "patient-1", "John Doe", "john.doe@example.com"))
        .isInstanceOf(StatusRuntimeException.class)
        .extracting(ex -> ((StatusRuntimeException) ex).getStatus().getCode())
        .isEqualTo(Status.Code.UNAVAILABLE);
  }
}
