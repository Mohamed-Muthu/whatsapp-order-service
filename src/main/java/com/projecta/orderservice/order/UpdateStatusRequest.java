package com.projecta.orderservice.order;

import jakarta.validation.constraints.NotNull;

/**
 * Body of PATCH /api/orders/{id}/status, for example {"status":"CONFIRMED"}.
 * An unknown value like "SHIPPED" is rejected with 400 before our code runs.
 */
public record UpdateStatusRequest(@NotNull OrderStatus status) {
}
