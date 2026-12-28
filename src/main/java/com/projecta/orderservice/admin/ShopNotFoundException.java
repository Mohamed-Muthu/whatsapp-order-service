package com.projecta.orderservice.admin;

public class ShopNotFoundException extends RuntimeException {

    public ShopNotFoundException(Long id) {
        super("Shop " + id + " not found");
    }
}
