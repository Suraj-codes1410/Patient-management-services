package com.pm.patientservice.grpc;

import billing.BillingRequest;
import billing.BillingResponse;
import billing.BillingServiceGrpc;
import com.pm.patientservice.kafka.TraceHopEmitter;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class BillingServiceGrpcClient {

  private static final Logger log = LoggerFactory.getLogger(
      BillingServiceGrpcClient.class);
  private static final Metadata.Key<String> TRACE_ID_KEY =
      Metadata.Key.of("x-trace-id", Metadata.ASCII_STRING_MARSHALLER);

  private final ManagedChannel channel;
  private final BillingServiceGrpc.BillingServiceBlockingStub blockingStub;
  private final long timeoutMs;

  public BillingServiceGrpcClient(
      @Value("${billing.service.address:localhost}") String serverAddress,
      @Value("${billing.service.grpc.port:9001}") int serverPort,
      @Value("${billing.service.grpc.timeout-ms:3000}") long timeoutMs) {

    log.info("Connecting to Billing Service GRPC service at {}:{} (timeout={}ms)",
        serverAddress, serverPort, timeoutMs);

    this.channel = ManagedChannelBuilder.forAddress(serverAddress,
        serverPort).usePlaintext().build();
    this.blockingStub = BillingServiceGrpc.newBlockingStub(channel);
    this.timeoutMs = timeoutMs;
  }

  public BillingResponse createBillingAccount(String patientId, String name,
      String email) {

    BillingRequest request = BillingRequest.newBuilder().setPatientId(patientId)
        .setName(name).setEmail(email).build();

    BillingServiceGrpc.BillingServiceBlockingStub stub = blockingStub
        .withDeadlineAfter(timeoutMs, TimeUnit.MILLISECONDS);
    String traceId = TraceHopEmitter.currentTraceId();
    if (traceId != null) {
      Metadata headers = new Metadata();
      headers.put(TRACE_ID_KEY, traceId);
      stub = stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
    }

    BillingResponse response = stub.createBillingAccount(request);
    log.info("Received response from billing service via GRPC: {}", response);
    return response;
  }

  @PreDestroy
  public void shutdown() {
    channel.shutdown();
    try {
      if (!channel.awaitTermination(5, TimeUnit.SECONDS)) {
        channel.shutdownNow();
      }
    } catch (InterruptedException e) {
      channel.shutdownNow();
      Thread.currentThread().interrupt();
    }
  }
}
