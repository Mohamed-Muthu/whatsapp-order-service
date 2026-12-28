package com.projecta.orderservice.admin;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Meta's "Phone number ID" for a WhatsApp business number. It is NOT the
 * phone number itself: you find it in the Meta developer dashboard under
 * WhatsApp > API Setup. It is only digits.
 */
public record LinkWhatsAppRequest(
        @NotBlank @Pattern(regexp = "\\d{5,50}", message = "must be only digits (Meta's Phone number ID)")
        String phoneNumberId) {
}
