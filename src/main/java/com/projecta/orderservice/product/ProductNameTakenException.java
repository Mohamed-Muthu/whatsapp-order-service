package com.projecta.orderservice.product;

public class ProductNameTakenException extends RuntimeException {

    public ProductNameTakenException(String name) {
        super("Your shop already has a product called '" + name + "'");
    }
}
