package com.projecta.orderservice.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Makes a token with the real encoder and reads it back with the real decoder.
 * No Spring needed: we build the same objects SecurityConfig builds.
 */
class TokenServiceTest {

    private final SecurityConfig config = new SecurityConfig();
    private final JwtProperties properties =
            new JwtProperties("test-secret-that-is-at-least-32-bytes-long", Duration.ofHours(1));
    private final SecretKey key = config.jwtSecretKey(properties);
    private final JwtDecoder decoder = config.jwtDecoder(key);

    private ShopOwner owner() {
        ShopOwner owner = new ShopOwner(3L, "owner", "{bcrypt}hash", Instant.now());
        ReflectionTestUtils.setField(owner, "id", 7L);
        return owner;
    }

    @Test
    void tokenCarriesOwnerAndExpiry() {
        TokenService service = new TokenService(config.jwtEncoder(key), properties, Clock.systemUTC());

        LoginResponse response = service.createToken(owner());
        Jwt jwt = decoder.decode(response.accessToken());

        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.expiresIn()).isEqualTo(3600);
        assertThat(jwt.getSubject()).isEqualTo("owner");
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("order-service");
        assertThat(jwt.<Long>getClaim("ownerId")).isEqualTo(7L);
        assertThat(jwt.<Long>getClaim("shopId")).isEqualTo(3L);
        assertThat(jwt.getClaimAsString("scope")).isEqualTo("owner");
        assertThat(jwt.getExpiresAt()).isEqualTo(jwt.getIssuedAt().plus(Duration.ofHours(1)));
    }

    @Test
    void adminTokenHasAdminRoleAndNoShop() {
        TokenService service = new TokenService(config.jwtEncoder(key), properties, Clock.systemUTC());

        Jwt jwt = decoder.decode(service.createAdminToken("admin", 1L).accessToken());

        assertThat(jwt.getSubject()).isEqualTo("admin");
        assertThat(jwt.getClaimAsString("scope")).isEqualTo("admin");
        assertThat(jwt.hasClaim("shopId")).isFalse();
    }

    @Test
    void expiredTokenIsRejected() {
        // A clock 2 hours in the past makes a token that expired 1 hour ago.
        Clock past = Clock.fixed(Instant.now().minus(Duration.ofHours(2)), ZoneOffset.UTC);
        TokenService service = new TokenService(config.jwtEncoder(key), properties, past);

        String token = service.createToken(owner()).accessToken();

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void tamperedTokenIsRejected() {
        TokenService service = new TokenService(config.jwtEncoder(key), properties, Clock.systemUTC());
        String token = service.createToken(owner()).accessToken();

        // Change the last character of the signature.
        char last = token.charAt(token.length() - 1);
        String tampered = token.substring(0, token.length() - 1) + (last == 'A' ? 'B' : 'A');

        assertThatThrownBy(() -> decoder.decode(tampered)).isInstanceOf(JwtException.class);
    }

    @Test
    void shortSecretStopsTheApp() {
        assertThatThrownBy(() -> new JwtProperties("too-short", Duration.ofHours(1)))
                .isInstanceOf(IllegalStateException.class);
    }
}
