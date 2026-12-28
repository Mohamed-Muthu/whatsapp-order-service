package com.projecta.orderservice.order;

/**
 * Thrown when someone asks for an order id that does not exist.
 * GlobalExceptionHandler turns it into 404 Not Found.
 */
public class OrderNotFoundException extends RuntimeException {

    public OrderNotFoundException(Long id) {
        super("Order " + id + " not found");
    }
}
