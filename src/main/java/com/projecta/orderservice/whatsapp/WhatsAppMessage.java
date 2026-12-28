package com.projecta.orderservice.whatsapp;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One message a customer sent to a shop on WhatsApp. */
@Entity
@Table(name = "whatsapp_messages")
public class WhatsAppMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "wa_message_id", nullable = false, unique = true)
    private String waMessageId;

    @Column(name = "shop_id", nullable = false)
    private Long shopId;

    @Column(name = "from_phone", nullable = false, length = 30)
    private String fromPhone;

    @Column(name = "message_type", nullable = false, length = 30)
    private String messageType;

    @Column(columnDefinition = "TEXT")
    private String text;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Column(nullable = false)
    private boolean replied;

    protected WhatsAppMessage() {
    }

    public WhatsAppMessage(String waMessageId, Long shopId, String fromPhone, String messageType,
                           String text, Instant receivedAt) {
        this.waMessageId = waMessageId;
        this.shopId = shopId;
        this.fromPhone = fromPhone;
        this.messageType = messageType;
        this.text = text;
        this.receivedAt = receivedAt;
    }

    public void markReplied() {
        this.replied = true;
    }

    public Long getId() { return id; }
    public String getWaMessageId() { return waMessageId; }
    public Long getShopId() { return shopId; }
    public String getFromPhone() { return fromPhone; }
    public String getMessageType() { return messageType; }
    public String getText() { return text; }
    public Instant getReceivedAt() { return receivedAt; }
    public boolean isReplied() { return replied; }
}
