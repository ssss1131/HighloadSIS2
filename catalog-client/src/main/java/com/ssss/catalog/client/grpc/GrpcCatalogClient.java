package com.ssss.catalog.client.grpc;

import com.ssss.catalog.api.CatalogServiceGrpc;
import com.ssss.catalog.api.CreateProductRequest;
import com.ssss.catalog.api.GetProductRequest;
import com.ssss.catalog.api.ListProductsRequest;
import com.ssss.catalog.api.ListProductsResponse;
import com.ssss.catalog.api.ProductMessage;
import com.ssss.catalog.client.CatalogClient;
import com.ssss.catalog.client.PayloadMeter;
import com.ssss.catalog.client.RetryPolicy;
import com.ssss.catalog.client.Retryer;
import com.ssss.catalog.client.model.NewProduct;
import com.ssss.catalog.client.model.Product;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;

import java.util.List;
import java.util.concurrent.TimeUnit;

public class GrpcCatalogClient implements CatalogClient {
    private static final Metadata.Key<String> FAULT_HEADER =
            Metadata.Key.of("x-simulate-fault", Metadata.ASCII_STRING_MARSHALLER);

    private final ManagedChannel channel;
    private final CatalogServiceGrpc.CatalogServiceBlockingStub stub;
    private final RetryPolicy policy;
    private final Retryer retryer;
    private final PayloadMeter payloadMeter = new PayloadMeter();
    private volatile String simulatedFault;

    public GrpcCatalogClient(String host, int port, RetryPolicy policy) {
        this.channel = ManagedChannelBuilder.forAddress(host, port).usePlaintext().build();
        this.stub = CatalogServiceGrpc.newBlockingStub(channel);
        this.policy = policy;
        this.retryer = new Retryer("grpc", policy, GrpcCatalogClient::isRetryable);
    }

    @Override
    public String protocol() {
        return "gRPC";
    }

    @Override
    public Product getProduct(String id) {
        GetProductRequest request = GetProductRequest.newBuilder().setId(id).build();
        return retryer.call("GetProduct", () -> {
            ProductMessage response = stubWithTimeout().getProduct(request);
            payloadMeter.record("GetProduct", request.getSerializedSize(), response.getSerializedSize());
            return toProduct(response);
        });
    }

    @Override
    public List<Product> listProducts(String category, int page, int pageSize) {
        ListProductsRequest request = ListProductsRequest.newBuilder()
                .setCategory(category).setPage(page).setPageSize(pageSize).build();
        return retryer.call("ListProducts", () -> {
            ListProductsResponse response = stubWithTimeout().listProducts(request);
            payloadMeter.record("ListProducts", request.getSerializedSize(), response.getSerializedSize());
            return response.getProductsList().stream().map(GrpcCatalogClient::toProduct).toList();
        });
    }

    @Override
    public Product createProduct(String idempotencyKey, NewProduct product) {
        CreateProductRequest request = CreateProductRequest.newBuilder()
                .setIdempotencyKey(idempotencyKey)
                .setName(product.name())
                .setDescription(product.description() == null ? "" : product.description())
                .setCategory(product.category())
                .setPriceCents(product.priceCents())
                .setStock(product.stock())
                .build();
        return retryer.call("CreateProduct", () -> {
            ProductMessage response = withSimulatedFault(stubWithTimeout()).createProduct(request);
            payloadMeter.record("CreateProduct", request.getSerializedSize(), response.getSerializedSize());
            return toProduct(response);
        });
    }

    private CatalogServiceGrpc.CatalogServiceBlockingStub stubWithTimeout() {
        return stub.withDeadlineAfter(policy.timeout().toMillis(), TimeUnit.MILLISECONDS);
    }

    private CatalogServiceGrpc.CatalogServiceBlockingStub withSimulatedFault(CatalogServiceGrpc.CatalogServiceBlockingStub s) {
        if (simulatedFault == null) {
            return s;
        }
        Metadata headers = new Metadata();
        headers.put(FAULT_HEADER, simulatedFault);
        return s.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
    }

    private static Product toProduct(ProductMessage m) {
        return new Product(m.getId(), m.getName(), m.getDescription(), m.getCategory(),
                m.getPriceCents(), m.getStock());
    }

    private static boolean isRetryable(Exception e) {
        if (e instanceof StatusRuntimeException grpcError) {
            Status.Code code = grpcError.getStatus().getCode();
            return code == Status.Code.UNAVAILABLE || code == Status.Code.DEADLINE_EXCEEDED;
        }
        return false;
    }

    @Override
    public void setSimulatedFault(String fault) {
        this.simulatedFault = fault;
    }

    @Override
    public int retryCount() {
        return retryer.retryCount();
    }

    @Override
    public PayloadMeter payloadMeter() {
        return payloadMeter;
    }

    @Override
    public void close() {
        channel.shutdownNow();
    }
}
