package com.projecta.orderservice.order;

import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Saves and loads orders from PostgreSQL.
 *
 * We only write this interface. Spring Data JPA creates the class behind it
 * at startup, with save(), findById(), findAll(), deleteById() and more.
 * JpaRepository<Order, Long> means: it stores Order objects whose id is a Long.
 *
 * Every query that reads orders includes the shop id, so one shop can never
 * load another shop's orders. We deliberately do NOT use the plain findById()
 * or findAll() for orders any more.
 */
public interface OrderRepository extends JpaRepository<Order, Long> {

    // SELECT * FROM orders WHERE id = ? AND shop_id = ?
    Optional<Order> findByIdAndShopId(Long id, Long shopId);

    // SELECT * FROM orders WHERE shop_id = ? ORDER BY ... LIMIT ... OFFSET ...
    Page<Order> findAllByShopId(Long shopId, Pageable pageable);
}
