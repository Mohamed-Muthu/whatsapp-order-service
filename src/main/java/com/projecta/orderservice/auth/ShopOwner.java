package com.projecta.orderservice.auth;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A person who can log in and manage orders. Stored in "shop_owners". */
@Entity
@Table(name = "shop_owners")
public class ShopOwner {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // The shop this owner works for. Stored as a plain id (not a whole Shop
    // object) because we only ever need the number, to filter orders.
    @Column(name = "shop_id", nullable = false)
    private Long shopId;

    @Column(nullable = false, unique = true, length = 50)
    private String username;

    // Only the BCrypt hash, never the real password.
    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ShopOwner() {
    }

    public ShopOwner(Long shopId, String username, String passwordHash, Instant createdAt) {
        this.shopId = shopId;
        this.username = username;
        this.passwordHash = passwordHash;
        this.createdAt = createdAt;
    }

    /** Stores the hash of a new password (never the password itself). */
    public void changePassword(String newPasswordHash) {
        this.passwordHash = newPasswordHash;
    }

    public Long getId() { return id; }
    public Long getShopId() { return shopId; }
    public String getUsername() { return username; }
    public String getPasswordHash() { return passwordHash; }
    public Instant getCreatedAt() { return createdAt; }
}
