package com.projecta.orderservice.order;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Checks every rule of the status diagram in one table.
 * @ParameterizedTest runs the same test once per row.
 */
class OrderStatusTest {

    @ParameterizedTest(name = "{0} -> {1} allowed: {2}")
    @CsvSource({
            "NEW,       CONFIRMED, true",
            "NEW,       CANCELLED, true",
            "NEW,       DELIVERED, false",
            "CONFIRMED, DELIVERED, true",
            "CONFIRMED, CANCELLED, true",
            "CONFIRMED, NEW,       false",
            "DELIVERED, CANCELLED, false",
            "DELIVERED, NEW,       false",
            "CANCELLED, CONFIRMED, false",
            "CANCELLED, NEW,       false"
    })
    void transitions(OrderStatus from, OrderStatus to, boolean allowed) {
        assertThat(from.canChangeTo(to)).isEqualTo(allowed);
    }
}
