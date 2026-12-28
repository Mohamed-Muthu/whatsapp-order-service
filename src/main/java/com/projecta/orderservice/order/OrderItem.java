package com.projecta.orderservice.order;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/**
 * One line of an order, for example "2 x Linen shirt at 1499.00".
 *
 * The name and price are COPIED from the product when the order is made
 * (a "snapshot"). If the shop changes the price tomorrow, yesterday's order
 * still shows what the customer actually paid.
 *
 * productId is empty for orders made before Milestone 10.
 *
 * We use BigDecimal for money, never double: double cannot store 0.1 exactly.
 */
@Embeddable
public record OrderItem(
        @Column(name = "product_id") Long productId,
        @Column(name = "product_name", nullable = false) String productName,
        @Column(nullable = false) int quantity,
        @Column(name = "unit_price", nullable = false, precision = 12, scale = 2) BigDecimal unitPrice) {

    public BigDecimal lineTotal() {
        return unitPrice.multiply(BigDecimal.valueOf(quantity));
    }
}
