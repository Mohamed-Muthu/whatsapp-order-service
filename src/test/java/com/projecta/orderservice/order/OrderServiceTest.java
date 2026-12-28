package com.projecta.orderservice.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;

import com.projecta.orderservice.menu.MenuChangedEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import com.projecta.orderservice.product.OutOfStockException;
import com.projecta.orderservice.product.Product;
import com.projecta.orderservice.product.ProductNotFoundException;
import com.projecta.orderservice.product.ProductRepository;
import com.projecta.orderservice.product.ProductUnavailableException;

/**
 * A plain unit test: no Spring and no database, so it runs in milliseconds.
 *
 * The repository is now an interface backed by PostgreSQL, so we replace it
 * with a Mockito mock. That way this test checks only our business rules.
 * The real database is tested separately in OrderRepositoryTest.
 */
@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    private static final Long SHOP = 1L;
    private static final Instant NOW = Instant.parse("2026-12-21T10:00:00Z");

    @Mock
    private OrderRepository repository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private ApplicationEventPublisher events;

    private OrderService service;

    private static final Long SHIRT_ID = 10L;
    private static final Long BELT_ID = 11L;
    private Product shirt;
    private Product belt;

    @BeforeEach
    void setUp() {
        Clock fixedClock = Clock.fixed(NOW, ZoneOffset.UTC);
        service = new OrderService(repository, productRepository, events, fixedClock);
        shirt = product(SHIRT_ID, "Linen shirt", "1499.00", 5);
        belt = product(BELT_ID, "Belt", "599.50", 3);
    }

    /** A product as if loaded from the database (the database sets the id). */
    private static Product product(Long id, String name, String price, int stock) {
        Product product = new Product(SHOP, name, new BigDecimal(price), stock, NOW);
        ReflectionTestUtils.setField(product, "id", id);
        return product;
    }

    private void productsExist() {
        lenient().when(productRepository.findByIdAndShopId(SHIRT_ID, SHOP)).thenReturn(Optional.of(shirt));
        lenient().when(productRepository.findByIdAndShopId(BELT_ID, SHOP)).thenReturn(Optional.of(belt));
    }

    @Test
    void createCalculatesTotalAndSetsDefaults() {
        // "When save is called, give back the same order it was given."
        when(repository.save(any(Order.class))).thenAnswer(call -> call.getArgument(0));
        productsExist();

        // The client sends only product ids and quantities.
        CreateOrderRequest request = new CreateOrderRequest(
                "Ravi", "+919800000001",
                List.of(
                        new CreateOrderRequest.Item(SHIRT_ID, 2),
                        new CreateOrderRequest.Item(BELT_ID, 1)));

        Order order = service.create(SHOP, request);

        assertThat(order.getTotal()).isEqualByComparingTo("3597.50"); // 2*1499 + 599.50
        assertThat(order.getStatus()).isEqualTo(OrderStatus.NEW);
        assertThat(order.getCreatedAt()).isEqualTo(NOW);
        assertThat(order.getItems()).hasSize(2);
        assertThat(order.getShopId()).isEqualTo(SHOP);
        // Name and price come from the product, not from the client.
        assertThat(order.getItems().get(0))
                .isEqualTo(new OrderItem(SHIRT_ID, "Linen shirt", 2, new BigDecimal("1499.00")));
        // Stock went down.
        assertThat(shirt.getStock()).isEqualTo(3);
        assertThat(belt.getStock()).isEqualTo(2);
        verify(repository).save(order); // check the service really saved it
        // Nothing sold out, so the cached WhatsApp menu stays as it is.
        verify(events, never()).publishEvent(any(MenuChangedEvent.class));
    }

    @Test
    void sellingTheLastItemClearsTheMenuCache() {
        when(repository.save(any(Order.class))).thenAnswer(call -> call.getArgument(0));
        productsExist();

        service.create(SHOP, new CreateOrderRequest("Ravi", "+91",
                List.of(new CreateOrderRequest.Item(BELT_ID, 3)))); // all 3 belts

        assertThat(belt.getStock()).isZero();
        verify(events).publishEvent(new MenuChangedEvent(SHOP));
    }

    @Test
    void cancellingASoldOutItemClearsTheMenuCache() {
        productsExist();
        belt.takeFromStock(3); // sold out
        Order order = new Order(SHOP, "Ravi", "+91",
                List.of(new OrderItem(BELT_ID, "Belt", 3, new BigDecimal("599.50"))),
                new BigDecimal("1798.50"), OrderStatus.NEW, NOW);
        when(repository.findByIdAndShopId(1L, SHOP)).thenReturn(Optional.of(order));

        service.changeStatus(SHOP, 1L, OrderStatus.CANCELLED);

        assertThat(belt.getStock()).isEqualTo(3);
        verify(events).publishEvent(new MenuChangedEvent(SHOP)); // back on the menu
    }

    @Test
    void notEnoughStockRefusesTheWholeOrder() {
        productsExist();
        CreateOrderRequest request = new CreateOrderRequest("Ravi", "+919800000001",
                List.of(new CreateOrderRequest.Item(SHIRT_ID, 9)));

        assertThatThrownBy(() -> service.create(SHOP, request))
                .isInstanceOf(OutOfStockException.class)
                .hasMessage("Only 5 left of 'Linen shirt'");
        verify(repository, never()).save(any());
    }

    @Test
    void inactiveProductCannotBeOrdered() {
        productsExist();
        belt.update("Belt", new BigDecimal("599.50"), 3, false);

        assertThatThrownBy(() -> service.create(SHOP, new CreateOrderRequest("Ravi", "+91",
                List.of(new CreateOrderRequest.Item(BELT_ID, 1)))))
                .isInstanceOf(ProductUnavailableException.class);
    }

    @Test
    void productOfAnotherShopIsNotFound() {
        when(productRepository.findByIdAndShopId(99L, SHOP)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(SHOP, new CreateOrderRequest("Ravi", "+91",
                List.of(new CreateOrderRequest.Item(99L, 1)))))
                .isInstanceOf(ProductNotFoundException.class)
                .hasMessage("Product 99 not found");
    }

    @Test
    void cancellingReturnsStock() {
        productsExist();
        Order order = new Order(SHOP, "Ravi", "+91",
                List.of(new OrderItem(BELT_ID, "Belt", 2, new BigDecimal("599.50"))),
                new BigDecimal("1199.00"), OrderStatus.NEW, NOW);
        when(repository.findByIdAndShopId(1L, SHOP)).thenReturn(Optional.of(order));

        service.changeStatus(SHOP, 1L, OrderStatus.CANCELLED);

        assertThat(belt.getStock()).isEqualTo(5); // 3 + 2 returned
    }

    @Test
    void getReturnsSavedOrder() {
        Order saved = new Order(SHOP, "Ravi", "+919800000001",
                List.of(new OrderItem(BELT_ID, "Belt", 1, new BigDecimal("599.50"))),
                new BigDecimal("599.50"), OrderStatus.NEW, NOW);
        when(repository.findByIdAndShopId(1L, SHOP)).thenReturn(Optional.of(saved));

        assertThat(service.get(SHOP, 1L)).isSameAs(saved);
    }

    @Test
    void changeStatusFollowsTheRules() {
        Order order = newOrder();
        when(repository.findByIdAndShopId(1L, SHOP)).thenReturn(Optional.of(order));

        service.changeStatus(SHOP, 1L, OrderStatus.CONFIRMED);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);

        service.changeStatus(SHOP, 1L, OrderStatus.DELIVERED);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.DELIVERED);

        // Each change is announced, so listeners (like WhatsApp updates) can react.
        ArgumentCaptor<OrderStatusChangedEvent> event = ArgumentCaptor.forClass(OrderStatusChangedEvent.class);
        verify(events, times(2)).publishEvent(event.capture());
        assertThat(event.getAllValues().get(1).previousStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(event.getAllValues().get(1).newStatus()).isEqualTo(OrderStatus.DELIVERED);
    }

    @Test
    void changeStatusRejectsInvalidMove() {
        Order order = newOrder();
        when(repository.findByIdAndShopId(1L, SHOP)).thenReturn(Optional.of(order));
        service.changeStatus(SHOP, 1L, OrderStatus.CONFIRMED);
        service.changeStatus(SHOP, 1L, OrderStatus.DELIVERED);

        assertThatThrownBy(() -> service.changeStatus(SHOP, 1L, OrderStatus.CANCELLED))
                .isInstanceOf(InvalidStatusChangeException.class)
                .hasMessage("Cannot change order status from DELIVERED to CANCELLED");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.DELIVERED); // unchanged
    }

    @Test
    void listAsksRepositoryForNewestFirst() {
        when(repository.findAllByShopId(eq(SHOP), any(Pageable.class))).thenReturn(Page.empty());

        service.list(SHOP, 2, 10);

        verify(repository).findAllByShopId(SHOP, PageRequest.of(2, 10, OrderService.NEWEST_FIRST));
    }

    private static Order newOrder() {
        return new Order(SHOP, "Ravi", "+919800000001",
                List.of(new OrderItem(BELT_ID, "Belt", 1, new BigDecimal("599.50"))),
                new BigDecimal("599.50"), OrderStatus.NEW, NOW);
    }

    @Test
    void orderOfAnotherShopIsNotFound() {
        // Shop 2 asks for order 1. The query includes shop 2, so it finds nothing.
        when(repository.findByIdAndShopId(1L, 2L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(2L, 1L))
                .isInstanceOf(OrderNotFoundException.class);
    }

    @Test
    void getUnknownIdThrowsNotFound() {
        when(repository.findByIdAndShopId(99L, SHOP)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(SHOP, 99L))
                .isInstanceOf(OrderNotFoundException.class)
                .hasMessage("Order 99 not found");
    }
}
