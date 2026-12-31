package com.pm.billingservice.grpc;

import billing.BillingRequest;
import billing.BillingResponse;
import billing.BillingServiceGrpc.BillingServiceImplBase;
import com.pm.billingservice.model.BillingAccount;
import com.pm.billingservice.repository.BillingAccountRepository;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import net.devh.boot.grpc.server.service.GrpcService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.core.KafkaTemplate;

@GrpcService
public class BillingGrpcService extends BillingServiceImplBase {

  static final String TRACE_TOPIC = "trace.events";
  private static final Logger log = LoggerFactory.getLogger(BillingGrpcService.class);

  private final BillingAccountRepository billingAccountRepository;
  private final KafkaTemplate<String, byte[]> kafkaTemplate;

  public BillingGrpcService(BillingAccountRepository billingAccountRepository) {
    this(billingAccountRepository, (KafkaTemplate<String, byte[]>) null);
  }

  @Autowired
  public BillingGrpcService(
      BillingAccountRepository billingAccountRepository,
      ObjectProvider<KafkaTemplate<String, byte[]>> kafkaTemplateProvider) {
    this(billingAccountRepository, kafkaTemplateProvider.getIfAvailable());
  }

  BillingGrpcService(
      BillingAccountRepository billingAccountRepository,
      KafkaTemplate<String, byte[]> kafkaTemplate) {
    this.billingAccountRepository = billingAccountRepository;
    this.kafkaTemplate = kafkaTemplate;
  }

  @Override
  public void createBillingAccount(BillingRequest billingRequest,
      StreamObserver<BillingResponse> responseObserver) {
    long startMs = System.currentTimeMillis();
    String patientId = billingRequest.getPatientId();
    if (patientId == null || patientId.isBlank()) {
      responseObserver.onError(Status.INVALID_ARGUMENT
          .withDescription("patientId is required")
          .asRuntimeException());
      return;
    }

    log.info("createBillingAccount request received for patientId={}", patientId);

    BillingAccount account = findOrCreateAccount(patientId);
    BillingResponse response = BillingResponse.newBuilder()
        .setAccountId(account.getId().toString())
        .setStatus(account.getStatus())
        .build();

    emitTraceHop(patientId, "OK", System.currentTimeMillis() - startMs);
    responseObserver.onNext(response);
    responseObserver.onCompleted();
  }

  private BillingAccount findOrCreateAccount(String patientId) {
    return billingAccountRepository.findByPatientId(patientId)
        .orElseGet(() -> {
          try {
            return billingAccountRepository.save(new BillingAccount(patientId, "ACTIVE"));
          } catch (DataIntegrityViolationException ex) {
            return billingAccountRepository.findByPatientId(patientId).orElseThrow(() -> ex);
          }
        });
  }

  private void emitTraceHop(String patientId, String status, long durationMs) {
    String traceId = BillingTraceServerInterceptor.TRACE_ID_CTX_KEY.get();
    if (kafkaTemplate == null || traceId == null || traceId.isBlank()) {
      return;
    }
    try {
      String safeTraceId = UUID.fromString(traceId.trim()).toString();
      String safePatientId = UUID.fromString(patientId.trim()).toString();
      String json = "{\"traceId\":\"" + safeTraceId
          + "\",\"patientId\":\"" + safePatientId
          + "\",\"service\":\"billing-service\""
          + ",\"hop\":\"billing_create_account\""
          + ",\"status\":\"" + status
          + "\",\"durationMs\":" + Math.max(durationMs, 0L)
          + ",\"createdAt\":\"" + Instant.now() + "\"}";
      byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
      kafkaTemplate.send(TRACE_TOPIC, safeTraceId, bytes)
          .whenComplete((res, ex) -> {
            if (ex != null) {
              log.warn("Failed to emit billing trace hop: {}", ex.getMessage());
            }
          });
    } catch (Exception ex) {
      log.warn("Failed to emit billing trace hop: {}", ex.getMessage());
    }
  }
}
