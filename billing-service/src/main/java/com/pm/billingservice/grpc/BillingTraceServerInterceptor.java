package com.pm.billingservice.grpc;

import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import net.devh.boot.grpc.server.interceptor.GrpcGlobalServerInterceptor;

@GrpcGlobalServerInterceptor
public class BillingTraceServerInterceptor implements ServerInterceptor {

  static final Metadata.Key<String> TRACE_ID_KEY =
      Metadata.Key.of("x-trace-id", Metadata.ASCII_STRING_MARSHALLER);
  static final Context.Key<String> TRACE_ID_CTX_KEY = Context.key("x-trace-id");

  @Override
  public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
      ServerCall<ReqT, RespT> call,
      Metadata headers,
      ServerCallHandler<ReqT, RespT> next) {
    String traceId = headers.get(TRACE_ID_KEY);
    Context ctx = (traceId != null && !traceId.isBlank())
        ? Context.current().withValue(TRACE_ID_CTX_KEY, traceId)
        : Context.current();
    return Contexts.interceptCall(ctx, call, headers, next);
  }
}
