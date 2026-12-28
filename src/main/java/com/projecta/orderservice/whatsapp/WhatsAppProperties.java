package com.projecta.orderservice.whatsapp;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The app.whatsapp.* settings. All three secrets come from Meta's developer
 * dashboard and must be set as environment variables, never written in code.
 *
 * @param verifyToken  a password YOU invent; Meta sends it back once, when you
 *                     register the webhook, to prove the URL is yours
 * @param appSecret    the Meta app's secret; Meta signs every message with it
 * @param accessToken  lets us SEND messages through Meta's API
 * @param apiBaseUrl   Meta's Graph API address, including its version
 * @param sendEnabled  false = only log the reply instead of sending it
 *                     (for testing on your computer without Meta)
 * @param statusTemplate name of the Meta-approved template for order updates
 *                     sent more than 24 hours after the customer last wrote
 */
@ConfigurationProperties("app.whatsapp")
public record WhatsAppProperties(
        String verifyToken,
        String appSecret,
        String accessToken,
        String apiBaseUrl,
        boolean sendEnabled,
        String statusTemplate) {

    public boolean isConfigured() {
        return appSecret != null && !appSecret.isBlank();
    }
}
