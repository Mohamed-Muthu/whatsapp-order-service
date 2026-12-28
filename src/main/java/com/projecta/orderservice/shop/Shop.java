package com.projecta.orderservice.shop;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A business that uses the system, for example "Sample Boutique".
 * Owners and orders belong to a shop through their shop_id column.
 */
@JsonPropertyOrder({"id", "name", "whatsappPhoneNumberId", "createdAt"})
@Entity
@Table(name = "shops")
public class Shop {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    // Meta's id for this shop's WhatsApp business number. Empty until linked.
    @Column(name = "whatsapp_phone_number_id", unique = true, length = 50)
    private String whatsappPhoneNumberId;

    protected Shop() {
    }

    public Shop(String name, Instant createdAt) {
        this.name = name;
        this.createdAt = createdAt;
    }

    /** Connects (or, with null, disconnects) a WhatsApp business number. */
    public void linkWhatsApp(String phoneNumberId) {
        this.whatsappPhoneNumberId = phoneNumberId;
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public Instant getCreatedAt() { return createdAt; }
    public String getWhatsappPhoneNumberId() { return whatsappPhoneNumberId; }
}
