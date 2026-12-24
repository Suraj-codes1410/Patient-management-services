package com.pm.billingservice.grpc;

import billing.BillingRequest;
import billing.BillingResponse;
import billing.BillingServiceGrpc.BillingServiceImplBase;
import com.pm.billingservice.model.BillingAccount;
import com.pm.billingservice.repository.BillingAccountRepository;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import net.devh.boot.grpc.server.service.GrpcService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;

@GrpcService
public class BillingGrpcService extends BillingServiceImplBase {

  private static final Logger log = LoggerFactory.getLogger(
      BillingGrpcService.class);

  private final BillingAccountRepository billingAccountRepository;

  public BillingGrpcService(BillingAccountRepository billingAccountRepository) {
    this.billingAccountRepository = billingAccountRepository;
  }

  @Override
  public void createBillingAccount(BillingRequest billingRequest,
      StreamObserver<BillingResponse> responseObserver) {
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
}
