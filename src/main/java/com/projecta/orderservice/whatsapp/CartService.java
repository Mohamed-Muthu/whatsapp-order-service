package com.projecta.orderservice.whatsapp;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A WhatsApp customer's cart (Milestone 22), kept in the database.
 *
 * The starter app kept carts in memory ("lost on restart"). Here every change
 * is a row in whatsapp_cart_items, so the cart survives restarts, new
 * versions and stop-all/start-all, and any copy of the app sees the same cart.
 */
@Service
public class CartService {

    private final CartItemRepository repository;
    private final Clock clock;

    public CartService(CartItemRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** What adding could not do. */
    public enum AddResult { ADDED, CART_FULL }

    /** Adds the products (product id -> quantity) to the cart. All or nothing. */
    @Transactional
    public AddResult add(Long shopId, String customerPhone, Map<Long, Integer> products) {
        Map<Long, Integer> current = lines(shopId, customerPhone);
        long newLines = products.keySet().stream().filter(id -> !current.containsKey(id)).count();
        if (current.size() + newLines > CartItem.MAX_LINES) {
            return AddResult.CART_FULL;
        }
        Instant now = Instant.now(clock);
        products.forEach((productId, quantity) -> repository.add(shopId, customerPhone, productId, quantity, now));
        return AddResult.ADDED;
    }

    /** The cart as product id -> quantity, in the order things were added. */
    @Transactional(readOnly = true)
    public Map<Long, Integer> lines(Long shopId, String customerPhone) {
        Map<Long, Integer> lines = new LinkedHashMap<>();
        for (CartItem item : repository.findByShopIdAndCustomerPhoneOrderByAddedAtAscIdAsc(shopId, customerPhone)) {
            lines.put(item.getProductId(), item.getQuantity());
        }
        return lines;
    }

    /**
     * Empties the cart and returns what was in it, in ONE transaction that locks the
     * rows first. If "Checkout" arrives twice at the same moment (a double tap), the
     * second one waits, then finds the cart empty: one order, never two.
     */
    @Transactional
    public Map<Long, Integer> takeAll(Long shopId, String customerPhone) {
        Map<Long, Integer> lines = new LinkedHashMap<>();
        for (CartItem item : repository.lockCart(shopId, customerPhone)) {
            lines.put(item.getProductId(), item.getQuantity());
        }
        repository.clear(shopId, customerPhone);
        return lines;
    }

    /** Puts lines back (when checkout failed), keeping what is already there. */
    @Transactional
    public void putBack(Long shopId, String customerPhone, Map<Long, Integer> lines) {
        Instant now = Instant.now(clock);
        lines.forEach((productId, quantity) -> repository.add(shopId, customerPhone, productId, quantity, now));
    }

    @Transactional
    public void clear(Long shopId, String customerPhone) {
        repository.clear(shopId, customerPhone);
    }

    @Transactional
    public void remove(Long shopId, String customerPhone, Collection<Long> productIds) {
        if (!productIds.isEmpty()) {
            repository.remove(shopId, customerPhone, List.copyOf(productIds));
        }
    }
}
