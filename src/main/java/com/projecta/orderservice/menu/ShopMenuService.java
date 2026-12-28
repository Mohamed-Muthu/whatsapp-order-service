package com.projecta.orderservice.menu;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.projecta.orderservice.product.ProductRepository;

/**
 * Reads a shop's WhatsApp menu, with a Redis cache in front of the database.
 *
 * {@code @Cacheable}: Spring first looks in the "menus" cache under the key
 * shopId (in Redis: "menus::5"). If it's there, this method is NOT run at all.
 * If not, the method runs, and Spring stores the result for next time.
 */
@Service
public class ShopMenuService {

    public static final String MENUS_CACHE = "menus";

    private static final Logger log = LoggerFactory.getLogger(ShopMenuService.class);

    private final ProductRepository productRepository;

    public ShopMenuService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    @Cacheable(cacheNames = MENUS_CACHE, key = "#shopId")
    @Transactional(readOnly = true)
    public Menu forShop(Long shopId) {
        // Only printed when the menu was NOT in the cache.
        log.info("Menu for shop {} read from the database", shopId);
        return new Menu(productRepository
                .findAllByShopIdAndActiveTrueAndStockGreaterThanOrderByNameAsc(shopId, 0)
                .stream()
                .map(product -> new MenuItem(product.getId(), product.getName(), product.getPrice()))
                .toList());
    }
}
