package com.projecta.orderservice.menu;

/**
 * "This shop's menu may look different now": a product was added or edited,
 * sold out, or came back in stock. MenuCacheEvictor then forgets the cached menu.
 */
public record MenuChangedEvent(Long shopId) {
}
