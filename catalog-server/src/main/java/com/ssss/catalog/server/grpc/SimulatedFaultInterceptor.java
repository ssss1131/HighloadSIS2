package com.ssss.catalog.server.grpc;

import com.ssss.catalog.server.service.SimulatedFault;
import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;

public class SimulatedFaultInterceptor implements ServerInterceptor {
    static final Context.Key<String> FAULT = Context.key("simulated-fault");

    private static final Metadata.Key<String> HEADER =
            Metadata.Key.of(SimulatedFault.HEADER, Metadata.ASCII_STRING_MARSHALLER);

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
        Context context = Context.current().withValue(FAULT, headers.get(HEADER));
        return Contexts.interceptCall(context, call, headers, next);
    }
}
