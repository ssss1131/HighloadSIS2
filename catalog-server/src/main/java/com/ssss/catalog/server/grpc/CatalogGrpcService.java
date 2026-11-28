package com.ssss.catalog.server.grpc;

import com.ssss.catalog.api.CatalogServiceGrpc;
import com.ssss.catalog.api.CreateProductRequest;
import com.ssss.catalog.api.GetProductRequest;
import com.ssss.catalog.api.ListProductsRequest;
import com.ssss.catalog.api.ListProductsResponse;
import com.ssss.catalog.api.ProductMessage;
import com.ssss.catalog.server.exception.CatalogException;
import com.ssss.catalog.server.exception.ConflictException;
import com.ssss.catalog.server.exception.NotFoundException;
import com.ssss.catalog.server.exception.UnavailableException;
import com.ssss.catalog.server.exception.ValidationException;
import com.ssss.catalog.server.model.Product;
import com.ssss.catalog.server.model.ProductPage;
import com.ssss.catalog.server.service.CatalogService;
import com.ssss.catalog.server.service.SimulatedFault;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

public class CatalogGrpcService extends CatalogServiceGrpc.CatalogServiceImplBase {
    private final CatalogService catalogService;

    public CatalogGrpcService(CatalogService catalogService) {
        this.catalogService = catalogService;
    }

    @Override
    public void getProduct(GetProductRequest request, StreamObserver<ProductMessage> responseObserver) {
        try {
            Product product = catalogService.getProduct(request.getId());
            responseObserver.onNext(ProtoMapper.toMessage(product));
            responseObserver.onCompleted();
        } catch (Exception e) {
            responseObserver.onError(toGrpcError(e));
        }
    }

    @Override
    public void listProducts(ListProductsRequest request, StreamObserver<ListProductsResponse> responseObserver) {
        try {
            ProductPage page = catalogService.listProducts(
                    request.getCategory(), request.getPage(), request.getPageSize(), request.getPageToken());
            ListProductsResponse.Builder response = ListProductsResponse.newBuilder()
                    .setNextPageToken(page.nextPageToken());
            page.products().forEach(p -> response.addProducts(ProtoMapper.toMessage(p)));
            responseObserver.onNext(response.build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            responseObserver.onError(toGrpcError(e));
        }
    }

    @Override
    public void createProduct(CreateProductRequest request, StreamObserver<ProductMessage> responseObserver) {
        try {
            SimulatedFault fault = SimulatedFault.parse(SimulatedFaultInterceptor.FAULT.get());
            Product product = catalogService.createProduct(
                    request.getIdempotencyKey(), ProtoMapper.toNewProduct(request), fault);
            responseObserver.onNext(ProtoMapper.toMessage(product));
            responseObserver.onCompleted();
        } catch (Exception e) {
            responseObserver.onError(toGrpcError(e));
        }
    }

    private static RuntimeException toGrpcError(Exception e) {
        Status status;
        if (e instanceof NotFoundException) {
            status = Status.NOT_FOUND;
        } else if (e instanceof ValidationException) {
            status = Status.INVALID_ARGUMENT;
        } else if (e instanceof ConflictException) {
            status = Status.FAILED_PRECONDITION;
        } else if (e instanceof UnavailableException) {
            status = Status.UNAVAILABLE;
        } else {
            status = Status.INTERNAL;
        }
        String message = e instanceof CatalogException ? e.getMessage() : "Internal error: " + e.getMessage();
        return status.withDescription(message).asRuntimeException();
    }
}
