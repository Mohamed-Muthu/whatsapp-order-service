package com.projecta.orderservice.menu;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.projecta.orderservice.product.Product;
import com.projecta.orderservice.product.ProductRequest;
import com.projecta.orderservice.product.ProductService;
import com.projecta.orderservice.shop.ShopRepository;
import com.projecta.orderservice.shop.Shop;

/**
 * Redis is down (port 1: nothing listens there). Customers must still get
 * the menu, straight from the database, and owners can still edit products.
 */
@SpringBootTest(properties = "spring.data.redis.port=1")
@Testcontainers
class MenuWithoutRedisTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer("apache/kafka:4.1.1");

    @Autowired private ShopMenuService menus;
    @Autowired private ProductService productService;
    @Autowired private ShopRepository shopRepository;

    @Test
    void menuStillWorksWithoutRedis() {
        Long shopId = shopRepository.save(new Shop("No Redis Shop", Instant.now())).getId();
        Product belt = productService.create(shopId,
                new ProductRequest("Belt", new BigDecimal("599.50"), 2, null));

        assertThat(menus.forShop(shopId).items()).extracting(MenuItem::name).containsExactly("Belt");

        // Clearing the cache fails quietly; the change is still saved.
        productService.update(shopId, belt.getId(), new ProductRequest("Belt", new BigDecimal("649.00"), 2, null));
        assertThat(menus.forShop(shopId).items().get(0).price()).isEqualByComparingTo("649.00");
    }
}
