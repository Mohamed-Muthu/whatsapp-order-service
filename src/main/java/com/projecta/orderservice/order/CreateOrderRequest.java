package com.projecta.orderservice.order;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * What the client sends to create an order.
 *
 * Since Milestone 10, an item is only a product id and a quantity.
 * The client can NOT send a name or a price any more: the server takes both
 * from the shop's own product list, so nobody can order a shirt for 1 rupee.
 */
public record CreateOrderRequest(
        @NotBlank String customerName,
        @NotBlank String customerPhone,
        @NotEmpty @Size(max = 50) List<@Valid Item> items) {

    public record Item(
            @NotNull Long productId,
            @Positive @Max(1000) int quantity) {
    }
}
