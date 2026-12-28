package com.projecta.orderservice.whatsapp;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One line of a WhatsApp customer's cart: which product, how many (Milestone 22). */
@Entity
@Table(name = "whatsapp_cart_items")
public class CartItem {

    /** Most of one product in one cart. Matches the CHECK in V11. */
    public static final int MAX_QUANTITY = 99;
    /** Most different products in one cart (an order allows 50; a chat rarely needs more than 20). */
    public static final int MAX_LINES = 20;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shop_id", nullable = false)
    private Long shopId;

    @Column(name = "customer_phone", nullable = false, length = 30)
    private String customerPhone;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "added_at", nullable = false)
    private Instant addedAt;

    protected CartItem() {
    }

    public Long getProductId() { return productId; }
    public int getQuantity() { return quantity; }
    public Instant getAddedAt() { return addedAt; }
}
