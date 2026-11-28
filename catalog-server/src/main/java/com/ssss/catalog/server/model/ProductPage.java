package com.ssss.catalog.server.model;

import java.util.List;

public record ProductPage(List<Product> products, String nextPageToken) {
}
