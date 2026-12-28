package com.projecta.orderservice.whatsapp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Reads an order from a customer's text, for example:
 *   "1 x2, 2 x1"   -> item 1 twice, item 2 once
 *   "1x2"  "1 x 2"  "1*2"  "1 × 2"  -> item 1 twice
 *   "3"            -> item 3 once
 *   one item per line also works
 *
 * If ANY part doesn't look like that (e.g. "Hi", "price?"), it is not an
 * order, and the customer simply gets the menu. We never guess.
 */
@Component
public class OrderMessageParser {

    /** One item number (1-999), optionally followed by x/X/×/* and a quantity (1-99). */
    private static final Pattern LINE = Pattern.compile("^\\s*(\\d{1,3})\\s*(?:[xX×*]\\s*(\\d{1,2}))?\\s*$");

    /** Item number on the menu (starting at 1) and how many. */
    public record Line(int menuNumber, int quantity) {
    }

    public Optional<List<Line>> parse(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        // LinkedHashMap keeps the customer's order, and adds up repeats:
        // "1 x2, 1 x1" becomes item 1 three times.
        Map<Integer, Integer> quantities = new LinkedHashMap<>();
        for (String part : text.split("[,;\\n]")) {
            if (part.isBlank()) {
                continue;
            }
            Matcher matcher = LINE.matcher(part);
            if (!matcher.matches()) {
                return Optional.empty();
            }
            int number = Integer.parseInt(matcher.group(1));
            int quantity = matcher.group(2) == null ? 1 : Integer.parseInt(matcher.group(2));
            if (number < 1 || quantity < 1) {
                return Optional.empty();
            }
            quantities.merge(number, quantity, Integer::sum);
        }
        if (quantities.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(quantities.entrySet().stream()
                .map(e -> new Line(e.getKey(), e.getValue()))
                .toList());
    }
}
