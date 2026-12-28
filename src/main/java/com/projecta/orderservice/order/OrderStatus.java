package com.projecta.orderservice.order;

import java.util.Set;

/**
 * The stages an order moves through, and which moves are allowed.
 *
 *   NEW ──> CONFIRMED ──> DELIVERED
 *    │          │
 *    └──────────┴──> CANCELLED
 *
 * DELIVERED and CANCELLED are final: nothing can come after them.
 *
 * The rules live inside the enum, so every part of the app (the REST API now,
 * WhatsApp and the iOS app later) follows exactly the same rules.
 */
public enum OrderStatus {
    NEW,
    CONFIRMED,
    DELIVERED,
    CANCELLED;

    /** The statuses this status may change to. */
    public Set<OrderStatus> allowedNext() {
        return switch (this) {
            case NEW -> Set.of(CONFIRMED, CANCELLED);
            case CONFIRMED -> Set.of(DELIVERED, CANCELLED);
            case DELIVERED, CANCELLED -> Set.of();
        };
    }

    public boolean canChangeTo(OrderStatus next) {
        return allowedNext().contains(next);
    }
}
