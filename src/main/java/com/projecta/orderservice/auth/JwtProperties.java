package com.projecta.orderservice.auth;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The app.jwt.* settings from application.properties, as a typed Java object.
 *
 * The check below stops the app at startup if the secret is too short,
 * instead of running with a key that is easy to guess.
 */
@ConfigurationProperties("app.jwt")
public record JwtProperties(String secret, Duration expiry) {

    public JwtProperties {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("app.jwt.secret (JWT_SECRET) must be at least 32 characters");
        }
        if (expiry == null) {
            expiry = Duration.ofHours(1);
        }
    }
}
