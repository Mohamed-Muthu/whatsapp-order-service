package com.projecta.orderservice.shop;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ShopRepository extends JpaRepository<Shop, Long> {

    /** Which shop owns the WhatsApp number a message was sent to? */
    Optional<Shop> findByWhatsappPhoneNumberId(String whatsappPhoneNumberId);
}
