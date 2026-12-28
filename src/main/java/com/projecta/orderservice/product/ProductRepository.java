package com.projecta.orderservice.product;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/** Like orders: every query includes the shop. */
public interface ProductRepository extends JpaRepository<Product, Long> {

    Optional<Product> findByIdAndShopId(Long id, Long shopId);

    Page<Product> findAllByShopId(Long shopId, Pageable pageable);

    /** What a customer can buy right now: active and in stock, A to Z. */
    List<Product> findAllByShopIdAndActiveTrueAndStockGreaterThanOrderByNameAsc(Long shopId, int minStock);

    boolean existsByShopIdAndNameIgnoreCase(Long shopId, String name);

    boolean existsByShopIdAndNameIgnoreCaseAndIdNot(Long shopId, String name, Long id);
}
