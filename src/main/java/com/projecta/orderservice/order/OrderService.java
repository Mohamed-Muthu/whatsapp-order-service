package com.projecta.orderservice.order;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.projecta.orderservice.menu.MenuChangedEvent;
import com.projecta.orderservice.product.Product;
import com.projecta.orderservice.product.ProductNotFoundException;
import com.projecta.orderservice.product.ProductRepository;

/**
 * The business rules for orders live here, not in the controller.
 *
 * Why a separate service? The controller only deals with HTTP. Later, orders
 * will also arrive from WhatsApp messages, and that code can call this same
 * service without going through HTTP.
 *
 * Every method takes the shopId first. The service never decides the shop
 * itself; the caller passes the shop from the owner's login token.
 */
@Service
public class OrderService {

    /** Newest first. The id breaks ties when two orders have the same time. */
    static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final OrderRepository repository;
    private final ProductRepository productRepository;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    // Constructor injection: Spring passes in the dependencies. In tests we can
    // pass our own (a Mockito mock and a fixed clock) without starting Spring.
    public OrderService(OrderRepository repository, ProductRepository productRepository,
                        ApplicationEventPublisher events, Clock clock) {
        this.events = events;
        this.repository = repository;
        this.productRepository = productRepository;
        this.clock = clock;
    }

    /**
     * @Transactional: the order, all its items AND the stock changes are saved
     * together, or not at all.
     */
    @Transactional
    public Order create(Long shopId, CreateOrderRequest request) {
        return create(shopId, request, OrderSource.API);
    }

    /**
     * The same rules for every source: the owner's app and WhatsApp both come
     * through here, so prices, stock and shop checks can never differ.
     */
    @Transactional
    public Order create(Long shopId, CreateOrderRequest request, OrderSource source) {
        List<OrderItem> items = new ArrayList<>();
        for (CreateOrderRequest.Item item : request.items()) {
            // Only products of THIS shop. Another shop's product id -> 404.
            Product product = productRepository.findByIdAndShopId(item.productId(), shopId)
                    .orElseThrow(() -> new ProductNotFoundException(item.productId()));
            // Refuses if inactive or not enough stock. If ANY item fails, the
            // whole transaction is rolled back, so no stock is taken at all.
            product.takeFromStock(item.quantity());
            if (product.getStock() == 0) {
                // Just sold out: it must disappear from the cached WhatsApp menu.
                events.publishEvent(new MenuChangedEvent(shopId));
            }
            items.add(new OrderItem(product.getId(), product.getName(), item.quantity(), product.getPrice()));
        }

        BigDecimal total = items.stream()
                .map(OrderItem::lineTotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        Order order = new Order(
                shopId,
                request.customerName(),
                request.customerPhone(),
                items,
                total,
                OrderStatus.NEW,
                Instant.now(clock),
                source);

        return repository.save(order);
    }

    /**
     * readOnly = true tells the database we will not change anything, which is a little faster.
     *
     * An order from ANOTHER shop gives the same 404 as an order that does not
     * exist. Answering "403 Forbidden" would tell an attacker the order exists.
     */
    @Transactional(readOnly = true)
    public Order get(Long shopId, Long id) {
        return repository.findByIdAndShopId(id, shopId)
                .orElseThrow(() -> new OrderNotFoundException(id));
    }

    /**
     * One page of orders, newest first.
     *
     * Why paging? A shop can have thousands of orders. Sending them all at once
     * would be slow on a phone, so the app asks for 20 at a time.
     * The sort order is fixed here, so every client sees the same order.
     */
    @Transactional(readOnly = true)
    public Page<Order> list(Long shopId, int page, int size) {
        return repository.findAllByShopId(shopId, PageRequest.of(page, size, NEWEST_FIRST));
    }

    /**
     * Changes the status, following the rules in OrderStatus.
     *
     * Notice there is no repository.save() call. Inside a transaction, JPA
     * watches the loaded order and writes any change to the database when the
     * method ends ("dirty checking").
     */
    @Transactional
    public Order changeStatus(Long shopId, Long id, OrderStatus next) {
        Order order = get(shopId, id);
        OrderStatus previous = order.getStatus();
        order.changeStatus(next);
        if (next == OrderStatus.CANCELLED) {
            returnStock(shopId, order);
        }
        // Announce the change. Nothing is sent yet: OrderEventPublisher waits
        // until this transaction is safely saved, and only then tells Kafka.
        events.publishEvent(new OrderStatusChangedEvent(order.getId(), shopId, order.getSource(),
                order.getCustomerName(), order.getCustomerPhone(), previous, next, Instant.now(clock)));
        return order;
    }

    /** A cancelled order gives its items back, so they can be sold again. */
    private void returnStock(Long shopId, Order order) {
        for (OrderItem item : order.getItems()) {
            if (item.productId() == null) {
                continue; // old order from before products existed
            }
            productRepository.findByIdAndShopId(item.productId(), shopId)
                    .ifPresent(product -> {
                        boolean wasSoldOut = product.getStock() == 0;
                        product.returnToStock(item.quantity());
                        if (wasSoldOut) {
                            // Back in stock: it must reappear on the cached WhatsApp menu.
                            events.publishEvent(new MenuChangedEvent(shopId));
                        }
                    });
        }
    }
}
