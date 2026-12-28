package com.projecta.orderservice.whatsapp;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface CartItemRepository extends JpaRepository<CartItem, Long> {

    /** The cart, in the order things were added. */
    List<CartItem> findByShopIdAndCustomerPhoneOrderByAddedAtAscIdAsc(Long shopId, String customerPhone);

    /** The same, with the rows locked until the transaction ends (SELECT ... FOR UPDATE). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM CartItem c WHERE c.shopId = :shopId AND c.customerPhone = :phone ORDER BY c.addedAt, c.id")
    List<CartItem> lockCart(@Param("shopId") Long shopId, @Param("phone") String customerPhone);

    long countByShopIdAndCustomerPhone(Long shopId, String customerPhone);

    /**
     * Adds to the cart in ONE statement: a new line, or more of a product that is
     * already there (never above 99). PostgreSQL's "ON CONFLICT" makes this safe
     * even if the customer taps twice and both messages arrive at the same moment.
     */
    @Modifying
    @Query(nativeQuery = true, value = """
            INSERT INTO whatsapp_cart_items (shop_id, customer_phone, product_id, quantity, added_at)
            VALUES (:shopId, :phone, :productId, LEAST(:quantity, 99), :now)
            ON CONFLICT (shop_id, customer_phone, product_id)
            DO UPDATE SET quantity = LEAST(whatsapp_cart_items.quantity + EXCLUDED.quantity, 99)
            """)
    void add(@Param("shopId") Long shopId, @Param("phone") String customerPhone,
             @Param("productId") Long productId, @Param("quantity") int quantity, @Param("now") Instant now);

    @Modifying
    @Query("DELETE FROM CartItem c WHERE c.shopId = :shopId AND c.customerPhone = :phone")
    void clear(@Param("shopId") Long shopId, @Param("phone") String customerPhone);

    @Modifying
    @Query("DELETE FROM CartItem c WHERE c.shopId = :shopId AND c.customerPhone = :phone AND c.productId IN :productIds")
    void remove(@Param("shopId") Long shopId, @Param("phone") String customerPhone,
                @Param("productIds") Collection<Long> productIds);
}
