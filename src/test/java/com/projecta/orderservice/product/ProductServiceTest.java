package com.projecta.orderservice.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.context.ApplicationEventPublisher;

import com.projecta.orderservice.menu.MenuChangedEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ProductServiceTest {

    private static final Long SHOP = 1L;
    private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");

    @Mock
    private ProductRepository repository;

    @Mock
    private ApplicationEventPublisher events;

    private ProductService service;

    @BeforeEach
    void setUp() {
        service = new ProductService(repository, events, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void createSavesProductForTheShop() {
        when(repository.save(any(Product.class))).thenAnswer(call -> call.getArgument(0));

        Product product = service.create(SHOP, new ProductRequest("Belt", new BigDecimal("599.50"), 10, null));

        assertThat(product.getShopId()).isEqualTo(SHOP);
        assertThat(product.isActive()).isTrue(); // "active" left out means true
        // A new product changes the WhatsApp menu, so its cache must be cleared.
        verify(events).publishEvent(new MenuChangedEvent(SHOP));
        assertThat(product.getStock()).isEqualTo(10);
    }

    @Test
    void sameNameInSameShopIsRefused() {
        when(repository.existsByShopIdAndNameIgnoreCase(SHOP, "belt")).thenReturn(true);

        assertThatThrownBy(() -> service.create(SHOP, new ProductRequest("belt", BigDecimal.ONE, 1, true)))
                .isInstanceOf(ProductNameTakenException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void updateChangesFields() {
        Product belt = new Product(SHOP, "Belt", new BigDecimal("599.50"), 10, NOW);
        when(repository.findByIdAndShopId(5L, SHOP)).thenReturn(Optional.of(belt));

        service.update(SHOP, 5L, new ProductRequest("Leather belt", new BigDecimal("699.00"), 4, false));

        assertThat(belt.getName()).isEqualTo("Leather belt");
        assertThat(belt.getPrice()).isEqualByComparingTo("699.00");
        assertThat(belt.getStock()).isEqualTo(4);
        assertThat(belt.isActive()).isFalse();
    }

    @Test
    void productOfAnotherShopIsNotFound() {
        when(repository.findByIdAndShopId(5L, 2L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(2L, 5L)).isInstanceOf(ProductNotFoundException.class);
    }

    @Test
    void stockRules() {
        Product belt = new Product(SHOP, "Belt", new BigDecimal("599.50"), 2, NOW);

        belt.takeFromStock(2);
        assertThat(belt.getStock()).isZero();
        assertThatThrownBy(() -> belt.takeFromStock(1))
                .isInstanceOf(OutOfStockException.class)
                .hasMessage("Only 0 left of 'Belt'");
        belt.returnToStock(1);
        assertThat(belt.getStock()).isEqualTo(1);
    }
}
