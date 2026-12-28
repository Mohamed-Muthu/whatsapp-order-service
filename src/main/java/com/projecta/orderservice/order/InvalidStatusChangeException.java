package com.projecta.orderservice.order;

/**
 * Thrown when a status change breaks the rules, for example DELIVERED -> CANCELLED.
 * GlobalExceptionHandler turns it into 409 Conflict.
 */
public class InvalidStatusChangeException extends RuntimeException {

    public InvalidStatusChangeException(OrderStatus from, OrderStatus to) {
        super("Cannot change order status from " + from + " to " + to);
    }
}
