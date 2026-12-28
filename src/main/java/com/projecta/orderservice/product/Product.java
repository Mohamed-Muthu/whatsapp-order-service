package com.projecta.orderservice.product;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/**
 * Something a shop sells, for example "Linen shirt, 1499.00, 12 in stock".
 */
@JsonPropertyOrder({"id", "name", "price", "stock", "active", "createdAt"})
@Entity
@Table(name = "products")
public class Product {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @JsonIgnore
    @Column(name = "shop_id", nullable = false)
    private Long shopId;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal price;

    @Column(nullable = false)
    private int stock;

    @Column(nullable = false)
    private boolean active = true;

    /**
     * Optimistic locking. JPA adds "AND version = ?" to every UPDATE and
     * increases the number. If two orders buy the last shirt at the same
     * moment, the second UPDATE finds the version already changed, changes
     * nothing, and fails. So we can never sell the same item twice.
     */
    @JsonIgnore
    @Version
    private long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Product() {
    }

    public Product(Long shopId, String name, BigDecimal price, int stock, Instant createdAt) {
        this.shopId = shopId;
        this.name = name;
        this.price = price;
        this.stock = stock;
        this.createdAt = createdAt;
    }

    /** The owner edits the product. */
    public void update(String name, BigDecimal price, int stock, boolean active) {
        this.name = name;
        this.price = price;
        this.stock = stock;
        this.active = active;
    }

    /** Takes items out of stock for an order. Refuses if there aren't enough. */
    public void takeFromStock(int quantity) {
        if (!active) {
            throw new ProductUnavailableException(name);
        }
        if (quantity > stock) {
            throw new OutOfStockException(name, stock);
        }
        stock -= quantity;
    }

    /** Puts items back, for example when an order is cancelled. */
    public void returnToStock(int quantity) {
        stock += quantity;
    }

    public Long getId() { return id; }
    public Long getShopId() { return shopId; }
    public String getName() { return name; }
    public BigDecimal getPrice() { return price; }
    public int getStock() { return stock; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
}
