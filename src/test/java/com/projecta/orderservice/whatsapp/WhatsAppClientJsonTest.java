package com.projecta.orderservice.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** The JSON we send Meta for buttons and lists (Milestone 22), checked against Meta's limits. */
class WhatsAppClientJsonTest {

    @Test
    @SuppressWarnings("unchecked")
    void buttonsLookLikeMetasExample() {
        Map<String, Object> body = WhatsAppClient.interactiveBody("919800000001", new WhatsAppReply.Buttons("Your cart",
                List.of(new WhatsAppReply.Button("CHECKOUT", "Checkout"),
                        new WhatsAppReply.Button("X", "A title that is far too long for a button"))));

        assertThat(body).containsEntry("type", "interactive").containsEntry("to", "919800000001");
        Map<String, Object> interactive = (Map<String, Object>) body.get("interactive");
        assertThat(interactive).containsEntry("type", "button");
        List<Map<String, Object>> buttons = (List<Map<String, Object>>) ((Map<String, Object>) interactive.get("action")).get("buttons");
        assertThat(buttons.get(0)).containsEntry("type", "reply")
                .containsEntry("reply", Map.of("id", "CHECKOUT", "title", "Checkout"));
        String longTitle = ((Map<String, String>) buttons.get(1).get("reply")).get("title");
        assertThat(longTitle).hasSize(20).endsWith("…"); // Meta refuses titles over 20 characters
    }

    @Test
    @SuppressWarnings("unchecked")
    void aListHasOneSectionWithTheRows() {
        Map<String, Object> body = WhatsAppClient.interactiveBody("919800000001", new WhatsAppReply.MenuList(
                "My Shop", "Pick something", "View menu",
                List.of(new WhatsAppReply.Row("P:7", "1. A very long product name indeed", "Rs. 30.00"))));

        Map<String, Object> interactive = (Map<String, Object>) body.get("interactive");
        assertThat(interactive).containsEntry("type", "list")
                .containsEntry("header", Map.of("type", "text", "text", "My Shop"));
        Map<String, Object> action = (Map<String, Object>) interactive.get("action");
        assertThat(action).containsEntry("button", "View menu");
        Map<String, Object> section = ((List<Map<String, Object>>) action.get("sections")).get(0);
        Map<String, String> row = ((List<Map<String, String>>) section.get("rows")).get(0);
        assertThat(row).containsEntry("id", "P:7").containsEntry("description", "Rs. 30.00");
        assertThat(row.get("title")).hasSize(24); // Meta's limit for a row title
    }

    @Test
    void moreThanTenRowsIsRefusedBeforeMetaSeesIt() {
        List<WhatsAppReply.Row> rows = java.util.stream.IntStream.rangeClosed(1, 11)
                .mapToObj(i -> new WhatsAppReply.Row("P:" + i, i + ". Item", "Rs. 1.00")).toList();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new WhatsAppReply.MenuList("S", "b", "View menu", rows))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
