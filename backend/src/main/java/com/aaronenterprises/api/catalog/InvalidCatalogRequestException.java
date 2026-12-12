package com.aaronenterprises.api.catalog;

public final class InvalidCatalogRequestException extends IllegalArgumentException {

    public InvalidCatalogRequestException(String message) {
        super(message);
    }

    public InvalidCatalogRequestException(String message, Throwable cause) {
        super(message, cause);
    }
}
