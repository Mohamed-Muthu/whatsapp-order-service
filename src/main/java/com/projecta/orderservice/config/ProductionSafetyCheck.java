package com.projecta.orderservice.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.projecta.orderservice.admin.BootstrapAdminProperties;
import com.projecta.orderservice.auth.BootstrapOwnerProperties;
import com.projecta.orderservice.auth.JwtProperties;
import com.projecta.orderservice.whatsapp.WhatsAppProperties;

/**
 * Runs only on AWS (Spring profile "aws"). Stops the app at startup if a
 * secret still has one of the local test values from compose.yaml.
 *
 * Why? Those values are written in our code, so anyone who reads it knows
 * them. With the local JWT secret, anyone could make their own login token.
 * Better that the app refuses to start than runs open on the internet.
 */
@Component
@Profile("aws")
public class ProductionSafetyCheck {

    /** Every local value that appears in application.properties or compose.yaml. */
    static final Set<String> LOCAL_VALUES = Set.of(
            "local-dev-secret-change-me-0123456789abcdef",
            "owner-pass-123",
            "admin-pass-123",
            "local-dev-verify-token",
            "local-dev-app-secret");

    static final int MIN_PASSWORD_LENGTH = 12;

    public ProductionSafetyCheck(JwtProperties jwt, BootstrapOwnerProperties owner,
                                 BootstrapAdminProperties admin, WhatsAppProperties whatsApp) {
        List<String> problems = new ArrayList<>();
        checkSecret(problems, "JWT_SECRET", jwt.secret());
        checkSecret(problems, "OWNER_PASSWORD", owner.password());
        checkSecret(problems, "ADMIN_PASSWORD", admin.password());
        checkSecret(problems, "WHATSAPP_VERIFY_TOKEN", whatsApp.verifyToken());
        checkSecret(problems, "WHATSAPP_APP_SECRET", whatsApp.appSecret());
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Not safe to start on AWS: " + String.join("; ", problems));
        }
    }

    private static void checkSecret(List<String> problems, String name, String value) {
        if (value == null || value.isBlank()) {
            problems.add(name + " is not set");
        } else if (LOCAL_VALUES.contains(value)) {
            problems.add(name + " still has the local test value");
        } else if (value.length() < MIN_PASSWORD_LENGTH) {
            problems.add(name + " is shorter than " + MIN_PASSWORD_LENGTH + " characters");
        }
    }
}
