package com.projecta.orderservice.product;

import java.time.Clock;
import java.time.Instant;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.projecta.orderservice.menu.MenuChangedEvent;

/** The owner's catalogue. Every method takes the shop from the token. */
@Service
public class ProductService {

    private final ProductRepository repository;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public ProductService(ProductRepository repository, ApplicationEventPublisher events, Clock clock) {
        this.repository = repository;
        this.events = events;
        this.clock = clock;
    }

    @Transactional
    public Product create(Long shopId, ProductRequest request) {
        if (repository.existsByShopIdAndNameIgnoreCase(shopId, request.name())) {
            throw new ProductNameTakenException(request.name());
        }
        Product product = new Product(shopId, request.name(), request.price(), request.stock(), Instant.now(clock));
        if (!request.activeOrDefault()) {
            product.update(request.name(), request.price(), request.stock(), false);
        }
        Product saved = repository.save(product);
        // The WhatsApp menu may change: clear its cache (after the save commits).
        events.publishEvent(new MenuChangedEvent(shopId));
        return saved;
    }

    @Transactional(readOnly = true)
    public Product get(Long shopId, Long id) {
        return repository.findByIdAndShopId(id, shopId)
                .orElseThrow(() -> new ProductNotFoundException(id));
    }

    /** Sorted by name, which is how a shop owner looks for a product. */
    @Transactional(readOnly = true)
    public Page<Product> list(Long shopId, int page, int size) {
        return repository.findAllByShopId(shopId,
                PageRequest.of(page, size, Sort.by("name").and(Sort.by("id"))));
    }

    @Transactional
    public Product update(Long shopId, Long id, ProductRequest request) {
        Product product = get(shopId, id);
        if (repository.existsByShopIdAndNameIgnoreCaseAndIdNot(shopId, request.name(), id)) {
            throw new ProductNameTakenException(request.name());
        }
        product.update(request.name(), request.price(), request.stock(), request.activeOrDefault());
        events.publishEvent(new MenuChangedEvent(shopId));
        return product; // saved automatically at the end of the transaction
    }
}
