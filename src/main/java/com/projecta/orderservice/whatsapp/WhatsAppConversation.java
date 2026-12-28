package com.projecta.orderservice.whatsapp;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * What we last showed one customer of one shop: the numbered menu.
 * "1" in the customer's reply means menuProductIds[0], "2" means [1], and so on.
 */
@Entity
@Table(name = "whatsapp_conversations")
public class WhatsAppConversation {

    /** After this, the prices or stock may have changed too much: send a fresh menu. */
    public static final Duration MENU_VALID_FOR = Duration.ofHours(24);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shop_id", nullable = false)
    private Long shopId;

    @Column(name = "customer_phone", nullable = false, length = 30)
    private String customerPhone;

    // A PostgreSQL array column (BIGINT[]). @JdbcTypeCode tells Hibernate so.
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "menu_product_ids", nullable = false)
    private Long[] menuProductIds;

    @Column(name = "menu_sent_at", nullable = false)
    private Instant menuSentAt;

    protected WhatsAppConversation() {
    }

    public WhatsAppConversation(Long shopId, String customerPhone) {
        this.shopId = shopId;
        this.customerPhone = customerPhone;
    }

    public void rememberMenu(List<Long> productIds, Instant sentAt) {
        this.menuProductIds = productIds.toArray(Long[]::new);
        this.menuSentAt = sentAt;
    }

    public boolean hasValidMenu(Instant now) {
        return menuProductIds != null && menuProductIds.length > 0
                && menuSentAt.plus(MENU_VALID_FOR).isAfter(now);
    }

    public List<Long> getMenuProductIds() {
        return menuProductIds == null ? List.of() : Arrays.asList(menuProductIds);
    }

    public Long getShopId() { return shopId; }
    public String getCustomerPhone() { return customerPhone; }
    public Instant getMenuSentAt() { return menuSentAt; }
}
