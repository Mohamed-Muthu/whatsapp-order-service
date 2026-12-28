package com.projecta.orderservice.product;

/** Not enough items left. The message says how many there are. */
public class OutOfStockException extends RuntimeException {

    public OutOfStockException(String name, int available) {
        super("Only " + available + " left of '" + name + "'");
    }
}
