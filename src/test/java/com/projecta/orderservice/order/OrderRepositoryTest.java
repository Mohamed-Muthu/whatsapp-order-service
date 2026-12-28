package com.projecta.orderservice.order;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.projecta.orderservice.shop.Shop;

/**
 * Tests the repository against a REAL PostgreSQL database.
 *
 * @Testcontainers + @Container start a fresh PostgreSQL in Docker before the
 * tests and throw it away after. @ServiceConnection tells Spring to connect to
 * it automatically (no URL or password to configure).
 *
 * @DataJpaTest starts only the JPA part of the app, and rolls back every test,
 * so tests never see each other's data.
 *
 * The tables are created by our Flyway files (V1, V2), the same as in production.
 *
 * Docker must be running for this test.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
class OrderRepositoryTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    private OrderRepository repository;

    @Autowired
    private TestEntityManager entityManager;

    private Long shopId;

    /** Every order needs a shop (the database enforces it), so make one first. */
    @BeforeEach
    void createShop() {
        shopId = entityManager.persist(new Shop("Test Shop", Instant.now())).getId();
    }

    @Test
    void ordersOfOtherShopsAreInvisible() {
        Long otherShopId = entityManager.persist(new Shop("Other Shop", Instant.now())).getId();
        Order order = repository.save(new Order(shopId, "Ravi", "+919800000001",
                List.of(new OrderItem(null, "Belt", 1, new BigDecimal("599.50"))),
                new BigDecimal("599.50"), OrderStatus.NEW, Instant.now()));

        assertThat(repository.findByIdAndShopId(order.getId(), shopId)).isPresent();
        assertThat(repository.findByIdAndShopId(order.getId(), otherShopId)).isEmpty();
        assertThat(repository.findAllByShopId(otherShopId, PageRequest.of(0, 20))).isEmpty();
    }

    @Test
    void savesAndLoadsOrderWithItems() {
        Order order = new Order(shopId, "Ravi", "+919800000001",
                List.of(
                        new OrderItem(null, "Linen shirt", 2, new BigDecimal("1499.00")),
                        new OrderItem(null, "Belt", 1, new BigDecimal("599.50"))),
                new BigDecimal("3597.50"), OrderStatus.NEW,
                Instant.parse("2026-12-21T10:00:00Z"));

        Order saved = repository.save(order);
        // Push the SQL to the database and forget the cached copy, so the next
        // line really reads from PostgreSQL instead of from memory.
        entityManager.flush();
        entityManager.clear();

        Order loaded = repository.findByIdAndShopId(saved.getId(), shopId).orElseThrow();

        assertThat(loaded.getId()).isNotNull();
        assertThat(loaded.getCustomerName()).isEqualTo("Ravi");
        assertThat(loaded.getTotal()).isEqualByComparingTo("3597.50");
        assertThat(loaded.getStatus()).isEqualTo(OrderStatus.NEW);
        assertThat(loaded.getItems())
                .extracting(OrderItem::productName)
                .containsExactly("Linen shirt", "Belt");
    }

    @Test
    void findAllReturnsNewestFirstInPages() {
        for (int day = 1; day <= 3; day++) {
            repository.save(new Order(shopId, "Customer " + day, "+91980000000" + day,
                    List.of(new OrderItem(null, "Belt", 1, new BigDecimal("599.50"))),
                    new BigDecimal("599.50"), OrderStatus.NEW,
                    Instant.parse("2026-12-0" + day + "T10:00:00Z")));
        }

        Page<Order> firstPage = repository.findAllByShopId(shopId, PageRequest.of(0, 2, OrderService.NEWEST_FIRST));

        assertThat(firstPage.getTotalElements()).isEqualTo(3);
        assertThat(firstPage.getTotalPages()).isEqualTo(2);
        assertThat(firstPage.getContent())
                .extracting(Order::getCustomerName)
                .containsExactly("Customer 3", "Customer 2");
    }

    @Autowired
    private Flyway flyway;

    /**
     * The test database starts empty, so Flyway must have run V1 to V9.
     * Hibernate's "validate" also passed, otherwise this test would not start:
     * that proves the SQL files match our @Entity classes.
     */
    @Test
    void flywayRanAllMigrations() {
        assertThat(flyway.info().applied())
                .extracting(migration -> migration.getVersion().getVersion())
                .containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11");
    }
}
