package com.projecta.orderservice.menu;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnore;

/**
 * A shop's WhatsApp menu: the products a customer can buy right now, A to Z.
 *
 * Why a small record instead of the Product entity? This is what we store in
 * Redis. A plain record turns into simple JSON, like
 * {"items":[{"productId":3,"name":"Belt","price":599.50}]},
 * and keeps database-only details (stock, version, ...) out of the cache.
 */
public record Menu(List<MenuItem> items) {

    public Menu {
        items = List.copyOf(items);
    }

    public List<Long> productIds() {
        return items.stream().map(MenuItem::productId).toList();
    }

    @JsonIgnore // a helper, not data: keep it out of the JSON in Redis
    public boolean isEmpty() {
        return items.isEmpty();
    }
}
