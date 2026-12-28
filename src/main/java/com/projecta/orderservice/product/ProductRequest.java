package com.projecta.orderservice.product;

import java.math.BigDecimal;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * Body for adding (POST) or editing (PUT) a product.
 * "active" is optional: if left out it means true.
 * @Digits: at most 10 digits before the point and 2 after, like the database column.
 */
public record ProductRequest(
        @NotBlank @Size(max = 100) String name,
        @NotNull @Positive @Digits(integer = 10, fraction = 2) BigDecimal price,
        @NotNull @PositiveOrZero Integer stock,
        Boolean active) {

    public boolean activeOrDefault() {
        return active == null || active;
    }
}
