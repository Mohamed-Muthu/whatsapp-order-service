package com.projecta.orderservice.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.projecta.orderservice.order.OrderStatusChangedEvent;

import tools.jackson.databind.ObjectMapper;

/**
 * Sends OrderStatusChangedEvent to Kafka.
 *
 * AFTER_COMMIT: this runs only once the status change is really saved in
 * PostgreSQL. If the save fails and is rolled back, nothing is sent, so a
 * customer can never be told "confirmed" about something that didn't happen.
 */
@Component
public class OrderEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(OrderEventPublisher.class);

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public OrderEventPublisher(KafkaTemplate<String, String> kafkaTemplate, ObjectMapper objectMapper) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void publish(OrderStatusChangedEvent event) {
        // Plain JSON text: any program, in any language, can read the topic.
        String json = objectMapper.writeValueAsString(event);
        // Key = order id: all events of one order stay in the same order.
        kafkaTemplate.send(KafkaTopics.ORDER_STATUS_CHANGED, String.valueOf(event.orderId()), json)
                .whenComplete((result, error) -> {
                    if (error != null) {
                        log.error("Could not publish status change of order {}: {}", event.orderId(), error.getMessage());
                    } else {
                        log.info("Published: order {} is now {}", event.orderId(), event.newStatus());
                    }
                });
        // send() returns at once; Kafka confirms in the background, so the
        // owner's request never waits for Kafka.
    }
}
