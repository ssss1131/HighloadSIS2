package com.ssss.catalog.server.exception;

public abstract class CatalogException extends RuntimeException {
    protected CatalogException(String message) {
        super(message);
    }
}
