package com.projecta.orderservice.menu;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.projecta.orderservice.order.CreateOrderRequest;
import com.projecta.orderservice.order.Order;
import com.projecta.orderservice.order.OrderService;
import com.projecta.orderservice.order.OrderStatus;
import com.projecta.orderservice.product.Product;
import com.projecta.orderservice.product.ProductRepository;
import com.projecta.orderservice.product.ProductRequest;
import com.projecta.orderservice.product.ProductService;
import com.projecta.orderservice.shop.Shop;
import com.projecta.orderservice.shop.ShopRepository;

/**
 * The menu cache with a real Redis: is the database really skipped, and is
 * the cache really cleared when the menu changes?
 *
 * The ProductRepository is a "spy": the real repository, but Mockito counts
 * how often it is called. One call = one trip to the database.
 */
@SpringBootTest
@Testcontainers
class MenuCacheFlowTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer("apache/kafka:4.1.1");

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);

    @Autowired private ShopMenuService menus;
    @Autowired private ProductService productService;
    @Autowired private OrderService orderService;
    @Autowired private ShopRepository shopRepository;
    @Autowired private StringRedisTemplate redisTemplate;

    @MockitoSpyBean
    private ProductRepository productRepository;

    private Long shopId;
    private Product belt;

    /** A fresh shop for every test, so the tests don't share cached menus. */
    @BeforeEach
    void setUp() {
        shopId = shopRepository.save(new Shop("Cache Shop " + System.nanoTime(), Instant.now())).getId();
        belt = productService.create(shopId, new ProductRequest("Belt", new BigDecimal("599.50"), 2, null));
        productService.create(shopId, new ProductRequest("Linen shirt", new BigDecimal("1499.00"), 5, null));
    }

    private void verifyDatabaseReads(int expected) {
        verify(productRepository, times(expected))
                .findAllByShopIdAndActiveTrueAndStockGreaterThanOrderByNameAsc(shopId, 0);
    }

    @Test
    void secondReadComesFromRedis() {
        Menu first = menus.forShop(shopId);
        Menu second = menus.forShop(shopId);

        assertThat(second).isEqualTo(first);
        assertThat(second.items()).extracting(MenuItem::name).containsExactly("Belt", "Linen shirt");
        verifyDatabaseReads(1); // the second time, the database was not asked

        // What Redis holds: readable JSON under "menus::<shopId>", for at most an hour.
        String json = redisTemplate.opsForValue().get("menus::" + shopId);
        assertThat(json).contains("\"name\":\"Belt\"").contains("599.5").doesNotContain("empty");
        assertThat(redisTemplate.getExpire("menus::" + shopId)).isBetween(1L, 3600L);
    }

    @Test
    void editingAProductClearsTheCache() {
        menus.forShop(shopId);

        productService.update(shopId, belt.getId(),
                new ProductRequest("Belt", new BigDecimal("649.00"), 2, null));

        Menu menu = menus.forShop(shopId);
        assertThat(menu.items().get(0).price()).isEqualByComparingTo("649.00");
        verifyDatabaseReads(2);
    }

    @Test
    void soldOutItemLeavesTheMenuAndComesBackWhenCancelled() {
        assertThat(menus.forShop(shopId).items()).hasSize(2);

        // Buy both belts: the belt is sold out.
        Order order = orderService.create(shopId, new CreateOrderRequest("Ravi", "+919800000001",
                List.of(new CreateOrderRequest.Item(belt.getId(), 2))));
        assertThat(menus.forShop(shopId).items()).extracting(MenuItem::name).containsExactly("Linen shirt");

        // Cancel: the belts are back in stock, and back on the menu.
        orderService.changeStatus(shopId, order.getId(), OrderStatus.CANCELLED);
        assertThat(menus.forShop(shopId).items()).extracting(MenuItem::name).containsExactly("Belt", "Linen shirt");
    }

    @Test
    void orderThatLeavesStockKeepsTheCache() {
        productService.update(shopId, belt.getId(),
                new ProductRequest("Belt", new BigDecimal("599.50"), 10, null));
        menus.forShop(shopId);

        orderService.create(shopId, new CreateOrderRequest("Ravi", "+919800000001",
                List.of(new CreateOrderRequest.Item(belt.getId(), 1)))); // 9 left

        menus.forShop(shopId);
        verifyDatabaseReads(1); // still from the cache: the menu looks the same
    }
}
