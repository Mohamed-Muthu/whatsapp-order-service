package com.projecta.orderservice.menu;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Forgets a shop's cached menu when its products change, so the next "Hi"
 * reads the new menu from the database.
 *
 * Why AFTER_COMMIT? If we cleared the cache before the change was saved,
 * another customer's "Hi" could read the OLD data in between and put it back
 * into the cache. After the commit, the database already has the new data.
 */
@Component
public class MenuCacheEvictor {

    private static final Logger log = LoggerFactory.getLogger(MenuCacheEvictor.class);

    private final CacheManager cacheManager;

    public MenuCacheEvictor(CacheManager cacheManager) {
        this.cacheManager = cacheManager;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(MenuChangedEvent event) {
        try {
            Cache menus = cacheManager.getCache(ShopMenuService.MENUS_CACHE);
            if (menus != null) {
                menus.evict(event.shopId());
                log.info("Menu cache cleared for shop {}", event.shopId());
            }
        } catch (RuntimeException e) {
            // Redis is down. The change is already saved, so we don't fail the
            // owner's request; the old menu expires by itself (see MenuCacheConfig).
            log.warn("Could not clear menu cache for shop {}: {}", event.shopId(), e.getMessage());
        }
    }
}
