package com.projecta.orderservice.whatsapp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Sends messages through Meta's WhatsApp Cloud API (text, buttons and lists):
 *   POST {apiBaseUrl}/{phone-number-id}/messages
 *   Authorization: Bearer {accessToken}
 *
 * Free text like this is only allowed within 24 hours after the customer
 * last wrote to us (Meta's "customer service window"). Since we always
 * answer a message the customer just sent, we are inside that window.
 */
@Component
public class WhatsAppClient {

    private static final Logger log = LoggerFactory.getLogger(WhatsAppClient.class);

    private final WhatsAppProperties properties;
    private final RestClient restClient;

    public WhatsAppClient(WhatsAppProperties properties, RestClient.Builder builder) {
        this.properties = properties;
        this.restClient = builder.baseUrl(properties.apiBaseUrl()).build();
    }

    /**
     * Sends one reply: text, text with buttons, or a list to pick from (Milestone 22).
     * See https://developers.facebook.com/documentation/business-messaging/whatsapp/messages/interactive-reply-buttons-messages
     */
    public void send(String phoneNumberId, String to, WhatsAppReply reply) {
        if (reply instanceof WhatsAppReply.Text text) {
            sendText(phoneNumberId, to, text.body());
            return;
        }
        if (!properties.sendEnabled()) {
            log.info("[WhatsApp dry run] to {}:\n{}", to, reply.allText());
            return;
        }
        restClient.post()
                .uri("/{phoneNumberId}/messages", phoneNumberId)
                .header("Authorization", "Bearer " + properties.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .body(interactiveBody(to, reply))
                .retrieve()
                .toBodilessEntity(); // throws if Meta answers with an error
        log.info("Sent WhatsApp reply to {}", to);
    }

    /** Meta's JSON for buttons or a list. Titles are cut to Meta's limits, or Meta refuses the message. */
    static Map<String, Object> interactiveBody(String to, WhatsAppReply reply) {
        Map<String, Object> interactive = new LinkedHashMap<>();
        switch (reply) {
            case WhatsAppReply.Buttons b -> {
                interactive.put("type", "button");
                interactive.put("body", Map.of("text", cut(b.body(), 1024)));
                interactive.put("action", Map.of("buttons", b.buttons().stream()
                        .map(button -> Map.of("type", "reply",
                                "reply", Map.of("id", button.id(), "title", cut(button.title(), 20))))
                        .toList()));
            }
            case WhatsAppReply.MenuList m -> {
                interactive.put("type", "list");
                interactive.put("header", Map.of("type", "text", "text", cut(m.header(), 60)));
                interactive.put("body", Map.of("text", cut(m.body(), 1024)));
                interactive.put("action", Map.of(
                        "button", cut(m.buttonLabel(), 20),
                        "sections", List.of(Map.of(
                                "title", "Menu",
                                "rows", m.rows().stream()
                                        .map(row -> Map.of("id", row.id(), "title", cut(row.title(), 24),
                                                "description", cut(row.description(), 72)))
                                        .toList()))));
            }
            case WhatsAppReply.Text t -> throw new IllegalArgumentException("text is sent by sendText");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("messaging_product", "whatsapp");
        body.put("recipient_type", "individual");
        body.put("to", to);
        body.put("type", "interactive");
        body.put("interactive", interactive);
        return body;
    }

    static String cut(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    public void sendText(String phoneNumberId, String to, String text) {
        if (!properties.sendEnabled()) {
            // Test mode: show what we WOULD send, without calling Meta.
            log.info("[WhatsApp dry run] to {}:\n{}", to, text);
            return;
        }
        Map<String, Object> body = Map.of(
                "messaging_product", "whatsapp",
                "recipient_type", "individual",
                "to", to,
                "type", "text",
                "text", Map.of("preview_url", false, "body", text));

        restClient.post()
                .uri("/{phoneNumberId}/messages", phoneNumberId)
                .header("Authorization", "Bearer " + properties.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .toBodilessEntity(); // throws if Meta answers with an error
        log.info("Sent WhatsApp reply to {}", to);
    }

    /**
     * Sends a TEMPLATE message: a text Meta has approved in advance, with
     * placeholders {{1}}, {{2}}, ... filled in from "parameters".
     * Needed when the customer last wrote more than 24 hours ago.
     */
    public void sendTemplate(String phoneNumberId, String to, String templateName, List<String> parameters) {
        if (!properties.sendEnabled()) {
            log.info("[WhatsApp dry run] template '{}' to {} with {}", templateName, to, parameters);
            return;
        }
        List<Map<String, String>> values = parameters.stream()
                .map(value -> Map.of("type", "text", "text", value))
                .toList();
        Map<String, Object> body = Map.of(
                "messaging_product", "whatsapp",
                "to", to,
                "type", "template",
                "template", Map.of(
                        "name", templateName,
                        "language", Map.of("code", "en"),
                        "components", List.of(Map.of("type", "body", "parameters", values))));

        restClient.post()
                .uri("/{phoneNumberId}/messages", phoneNumberId)
                .header("Authorization", "Bearer " + properties.accessToken())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .toBodilessEntity();
        log.info("Sent WhatsApp template '{}' to {}", templateName, to);
    }
}
