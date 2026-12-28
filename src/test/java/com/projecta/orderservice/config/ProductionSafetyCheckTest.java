package com.projecta.orderservice.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import com.projecta.orderservice.admin.BootstrapAdminProperties;
import com.projecta.orderservice.auth.BootstrapOwnerProperties;
import com.projecta.orderservice.auth.JwtProperties;
import com.projecta.orderservice.whatsapp.WhatsAppProperties;

class ProductionSafetyCheckTest {

    private static final String STRONG_JWT = "a-long-random-value-from-aws-secrets-manager-xyz";

    private static WhatsAppProperties whatsApp(String verifyToken, String appSecret) {
        return new WhatsAppProperties(verifyToken, appSecret, "token", "https://graph.facebook.com/v26.0",
                true, "order_status_update");
    }

    @Test
    void localTestValuesStopTheApp() {
        assertThatThrownBy(() -> new ProductionSafetyCheck(
                new JwtProperties("local-dev-secret-change-me-0123456789abcdef", Duration.ofHours(1)),
                new BootstrapOwnerProperties("My Shop", "owner", "owner-pass-123"),
                new BootstrapAdminProperties("admin", "admin-pass-123"),
                whatsApp("local-dev-verify-token", "")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET still has the local test value")
                .hasMessageContaining("OWNER_PASSWORD still has the local test value")
                .hasMessageContaining("ADMIN_PASSWORD still has the local test value")
                .hasMessageContaining("WHATSAPP_VERIFY_TOKEN still has the local test value")
                .hasMessageContaining("WHATSAPP_APP_SECRET is not set");
    }

    @Test
    void shortPasswordStopsTheApp() {
        assertThatThrownBy(() -> new ProductionSafetyCheck(
                new JwtProperties(STRONG_JWT, Duration.ofHours(1)),
                new BootstrapOwnerProperties("My Shop", "owner", "short"),
                new BootstrapAdminProperties("admin", "Another-Strong-Pass-1"),
                whatsApp("my-own-verify-token", "meta-app-secret-123")))
                .hasMessage("Not safe to start on AWS: OWNER_PASSWORD is shorter than 12 characters");
    }

    @Test
    void realValuesAreAccepted() {
        assertThatCode(() -> new ProductionSafetyCheck(
                new JwtProperties(STRONG_JWT, Duration.ofHours(1)),
                new BootstrapOwnerProperties("Sample Boutique", "owner", "Strong-Owner-Pass-1"),
                new BootstrapAdminProperties("admin", "Another-Strong-Pass-1"),
                whatsApp("my-own-verify-token", "meta-app-secret-123")))
                .doesNotThrowAnyException();
    }
}
