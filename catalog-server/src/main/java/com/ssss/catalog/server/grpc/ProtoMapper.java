package com.ssss.catalog.server.grpc;

import com.ssss.catalog.api.CreateProductRequest;
import com.ssss.catalog.api.ProductMessage;
import com.ssss.catalog.server.model.NewProduct;
import com.ssss.catalog.server.model.Product;

public final class ProtoMapper {
    private ProtoMapper() {
    }

    public static ProductMessage toMessage(Product p) {
        return ProductMessage.newBuilder()
                .setId(p.id())
                .setName(p.name())
                .setDescription(p.description())
                .setCategory(p.category())
                .setPriceCents(p.priceCents())
                .setStock(p.stock())
                .build();
    }

    public static NewProduct toNewProduct(CreateProductRequest r) {
        return new NewProduct(r.getName(), r.getDescription(), r.getCategory(), r.getPriceCents(), r.getStock());
    }
}
