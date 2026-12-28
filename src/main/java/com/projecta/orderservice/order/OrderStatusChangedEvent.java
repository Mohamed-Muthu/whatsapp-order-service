package com.projecta.orderservice.order;

import java.time.Instant;

/**
 * "Order 12 of shop 1 went from NEW to CONFIRMED."
 *
 * An event describes something that HAS happened (past tense). It carries
 * everything a listener needs, so the listener doesn't have to load the
 * order again. It is sent to Kafka as JSON.
 */
public record OrderStatusChangedEvent(
        Long orderId,
        Long shopId,
        OrderSource source,
        String customerName,
        String customerPhone,
        OrderStatus previousStatus,
        OrderStatus newStatus,
        Instant changedAt) {
}
