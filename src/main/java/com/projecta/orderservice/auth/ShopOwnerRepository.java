package com.projecta.orderservice.auth;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data reads the method NAME and writes the query for us:
 * findByUsername -> SELECT * FROM shop_owners WHERE username = ?
 */
public interface ShopOwnerRepository extends JpaRepository<ShopOwner, Long> {

    Optional<ShopOwner> findByUsername(String username);
}
