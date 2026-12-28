package com.projecta.orderservice.whatsapp;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Locale;

/** Writes amounts the Indian way, e.g. "Rs. 1,499.00". */
final class Money {

    private static final Locale INDIA = Locale.of("en", "IN");

    private Money() {
    }

    static String format(BigDecimal amount) {
        // NumberFormat is not thread-safe, so we make a new one each time.
        NumberFormat format = NumberFormat.getNumberInstance(INDIA);
        format.setMinimumFractionDigits(2);
        format.setMaximumFractionDigits(2);
        return "Rs. " + format.format(amount);
    }
}
