package com.projecta.orderservice.product;

public class ProductUnavailableException extends RuntimeException {

    public ProductUnavailableException(String name) {
        super("Product '" + name + "' is no longer available");
    }
}
