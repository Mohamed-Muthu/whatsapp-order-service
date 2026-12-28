package com.projecta.orderservice.whatsapp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

/**
 * Checks that a webhook call really comes from Meta.
 *
 * Meta computes HMAC-SHA256 of the exact request body, using our app secret
 * as the key, and sends it in the header:
 *     X-Hub-Signature-256: sha256=<64 hex characters>
 * We compute the same thing. Only someone who knows the app secret (Meta and
 * us) can produce a matching value, and changing even one character of the
 * body changes the result completely.
 */
@Component
public class WebhookSignatureVerifier {

    private static final String PREFIX = "sha256=";

    private final WhatsAppProperties properties;

    public WebhookSignatureVerifier(WhatsAppProperties properties) {
        this.properties = properties;
    }

    public boolean isValid(byte[] body, String signatureHeader) {
        if (!properties.isConfigured() || signatureHeader == null || !signatureHeader.startsWith(PREFIX)) {
            return false;
        }
        byte[] expected = sign(body, properties.appSecret());
        byte[] received;
        try {
            received = HexFormat.of().parseHex(signatureHeader.substring(PREFIX.length()).toLowerCase());
        } catch (IllegalArgumentException notHex) {
            return false;
        }
        // MessageDigest.isEqual takes the same time whether the first or the
        // last byte differs, so an attacker can't guess the signature byte by
        // byte by measuring how long we take to answer.
        return MessageDigest.isEqual(expected, received);
    }

    /** HMAC-SHA256 of the body with the secret. Also used by the tests to sign fake messages. */
    public static byte[] sign(byte[] body, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(body);
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 is not available", e);
        }
    }
}
