package com.projecta.orderservice.whatsapp;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface WhatsAppMessageRepository extends JpaRepository<WhatsAppMessage, Long> {

    boolean existsByWaMessageId(String waMessageId);

    List<WhatsAppMessage> findAllByShopIdOrderByReceivedAtAsc(Long shopId);

    /** The customer's most recent message to this shop (for Meta's 24-hour rule). */
    Optional<WhatsAppMessage> findFirstByShopIdAndFromPhoneOrderByReceivedAtDesc(Long shopId, String fromPhone);
}
