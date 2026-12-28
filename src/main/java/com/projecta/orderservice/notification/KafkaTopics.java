package com.projecta.orderservice.notification;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Our Kafka topics, and what happens when a listener fails.
 *
 * A topic is like a named, ordered log of events. Producers append to it;
 * listeners read from it at their own pace.
 */
@Configuration
public class KafkaTopics {

    public static final String ORDER_STATUS_CHANGED = "order-status-changed";
    /** "Dead letter topic": events that failed every retry are parked here to look at later. */
    public static final String ORDER_STATUS_CHANGED_DLT = ORDER_STATUS_CHANGED + ".DLT";

    /**
     * 3 partitions = up to 3 listeners can work in parallel later.
     * Events with the same key (the order id) always go to the same
     * partition, so the updates of ONE order are always handled in order
     * (CONFIRMED before DELIVERED).
     */
    @Bean
    public NewTopic orderStatusChangedTopic() {
        return TopicBuilder.name(ORDER_STATUS_CHANGED).partitions(3).replicas(1).build();
    }

    @Bean
    public NewTopic orderStatusChangedDeadLetterTopic() {
        return TopicBuilder.name(ORDER_STATUS_CHANGED_DLT).partitions(1).replicas(1).build();
    }

    /**
     * If a listener throws (for example Meta's API is down), try again
     * 3 more times, 2 seconds apart. If it still fails, move the event to the
     * dead letter topic and carry on with the next one, so one bad event
     * can't block all the others.
     */
    @Bean
    public DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafkaTemplate) {
        DeadLetterPublishingRecoverer toDeadLetterTopic = new DeadLetterPublishingRecoverer(kafkaTemplate,
                (record, exception) -> new org.apache.kafka.common.TopicPartition(ORDER_STATUS_CHANGED_DLT, 0));
        return new DefaultErrorHandler(toDeadLetterTopic, new FixedBackOff(2000L, 3));
    }
}
