package com.projecta.orderservice.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;

class WebhookSignatureVerifierTest {

    private static final String SECRET = "test-app-secret";
    private final WebhookSignatureVerifier verifier = new WebhookSignatureVerifier(
            new WhatsAppProperties("verify", SECRET, "", "http://unused", false, "order_status_update"));

    private static String header(byte[] body, String secret) {
        return "sha256=" + HexFormat.of().formatHex(WebhookSignatureVerifier.sign(body, secret));
    }

    @Test
    void correctSignatureIsAccepted() {
        byte[] body = "{\"object\":\"whatsapp_business_account\"}".getBytes(StandardCharsets.UTF_8);
        assertThat(verifier.isValid(body, header(body, SECRET))).isTrue();
    }

    @Test
    void changedBodyIsRejected() {
        byte[] body = "{\"amount\":100}".getBytes(StandardCharsets.UTF_8);
        String signature = header(body, SECRET);
        byte[] tampered = "{\"amount\":999}".getBytes(StandardCharsets.UTF_8);
        assertThat(verifier.isValid(tampered, signature)).isFalse();
    }

    @Test
    void wrongSecretIsRejected() {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        assertThat(verifier.isValid(body, header(body, "attacker-guess"))).isFalse();
    }

    @Test
    void missingOrMalformedHeaderIsRejected() {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        assertThat(verifier.isValid(body, null)).isFalse();
        assertThat(verifier.isValid(body, "md5=abc")).isFalse();
        assertThat(verifier.isValid(body, "sha256=not-hex")).isFalse();
    }

    @Test
    void withoutSecretEverythingIsRejected() {
        WebhookSignatureVerifier unconfigured = new WebhookSignatureVerifier(
                new WhatsAppProperties("verify", "", "", "http://unused", false, "order_status_update"));
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        assertThat(unconfigured.isValid(body, header(body, "anything"))).isFalse();
    }
}
