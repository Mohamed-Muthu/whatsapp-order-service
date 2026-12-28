package com.projecta.orderservice.whatsapp;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * One answer to a customer (Milestone 22). WhatsApp has several kinds; we use three:
 *
 *   Text     plain text
 *   Buttons  text with up to 3 buttons under it ("Add more", "Checkout", "Clear cart")
 *   MenuList text with one button that opens a list to pick from (up to 10 rows)
 *
 * Each button and row has an id (like "CHECKOUT" or "P:7"). When the customer
 * taps it, Meta sends us that id back, so we know what was chosen. The title is
 * only what the customer sees.
 */
public sealed interface WhatsAppReply {

    /** Meta's limits. Longer titles are cut (see WhatsAppClient). */
    int MAX_BUTTONS = 3;
    int MAX_ROWS = 10;

    String body();

    /** Everything the customer sees, as plain text: for the log and for tests. */
    default String allText() {
        return switch (this) {
            case Text t -> t.body();
            case Buttons b -> b.body() + "\n" + b.buttons().stream()
                    .map(button -> "[" + button.title() + "]").collect(Collectors.joining(" "));
            case MenuList m -> Stream.concat(
                    Stream.of(m.header(), m.body(), "[" + m.buttonLabel() + "]"),
                    m.rows().stream().map(row -> row.title() + " - " + row.description()))
                    .collect(Collectors.joining("\n"));
        };
    }

    record Text(String body) implements WhatsAppReply {
    }

    record Buttons(String body, List<Button> buttons) implements WhatsAppReply {
        public Buttons {
            if (buttons.isEmpty() || buttons.size() > MAX_BUTTONS) {
                throw new IllegalArgumentException("WhatsApp allows 1 to 3 buttons");
            }
            buttons = List.copyOf(buttons);
        }
    }

    record MenuList(String header, String body, String buttonLabel, List<Row> rows) implements WhatsAppReply {
        public MenuList {
            if (rows.isEmpty() || rows.size() > MAX_ROWS) {
                throw new IllegalArgumentException("WhatsApp allows 1 to 10 rows");
            }
            rows = List.copyOf(rows);
        }
    }

    record Button(String id, String title) {
    }

    record Row(String id, String title, String description) {
    }
}
