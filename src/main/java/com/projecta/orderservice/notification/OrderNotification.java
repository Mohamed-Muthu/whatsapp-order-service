package com.projecta.orderservice.notification;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.projecta.orderservice.order.OrderStatus;

/** A record that the customer was told about one status of one order. */
@Entity
@Table(name = "order_notifications")
public class OrderNotification {

    /** How we sent it: free text (inside 24 hours) or an approved template. */
    public enum Channel { WHATSAPP_TEXT, WHATSAPP_TEMPLATE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false)
    private Long orderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OrderStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private Channel channel;

    @Column(name = "sent_at", nullable = false)
    private Instant sentAt;

    protected OrderNotification() {
    }

    public OrderNotification(Long orderId, OrderStatus status, Channel channel, Instant sentAt) {
        this.orderId = orderId;
        this.status = status;
        this.channel = channel;
        this.sentAt = sentAt;
    }

    public Long getOrderId() { return orderId; }
    public OrderStatus getStatus() { return status; }
    public Channel getChannel() { return channel; }
    public Instant getSentAt() { return sentAt; }
}
