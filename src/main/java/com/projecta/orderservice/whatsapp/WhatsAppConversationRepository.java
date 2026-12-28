package com.projecta.orderservice.whatsapp;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface WhatsAppConversationRepository extends JpaRepository<WhatsAppConversation, Long> {

    Optional<WhatsAppConversation> findByShopIdAndCustomerPhone(Long shopId, String customerPhone);
}
