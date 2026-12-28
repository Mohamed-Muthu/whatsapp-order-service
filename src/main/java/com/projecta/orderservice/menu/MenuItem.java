package com.projecta.orderservice.menu;

import java.math.BigDecimal;

/** One line of the WhatsApp menu. Only what the customer sees, plus the id to order it. */
public record MenuItem(Long productId, String name, BigDecimal price) {
}
