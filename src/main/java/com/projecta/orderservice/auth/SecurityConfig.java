package com.projecta.orderservice.auth;

import java.nio.charset.StandardCharsets;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.web.SecurityFilterChain;

import com.projecta.orderservice.admin.BootstrapAdminProperties;
import com.projecta.orderservice.whatsapp.WhatsAppProperties;

/**
 * Who may call what, and how tokens are made and checked.
 *
 * @EnableConfigurationProperties turns the app.jwt.*, app.bootstrap-owner.* and
 * app.bootstrap-admin.* settings into Java objects.
 * It sits here so that tests which load only this class get them too.
 */
@Configuration
@EnableConfigurationProperties({JwtProperties.class, BootstrapOwnerProperties.class,
        BootstrapAdminProperties.class,
        WhatsAppProperties.class})
public class SecurityConfig {

    /**
     * The rules for every request, checked before it reaches a controller.
     */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                // The rules are checked from top to bottom; the first match wins.
                .authorizeHttpRequests(auth -> auth
                        // Open to everyone: the health check (AWS calls it) and
                        // the two logins. "/error" is where Spring sends errors;
                        // leaving it open lets clients see the real message.
                        .requestMatchers("/api/health", "/api/auth/login", "/api/admin/login", "/error").permitAll()
                        // Refresh and logout carry their own proof: the refresh token.
                        .requestMatchers("/api/auth/refresh", "/api/auth/logout").permitAll()
                        // Changing the password needs a logged-in owner.
                        .requestMatchers("/api/auth/change-password").hasAuthority("SCOPE_" + TokenService.ROLE_OWNER)
                        // Meta calls the webhook WITHOUT a login token. Instead,
                        // every message is checked with Meta's signature in
                        // WhatsAppWebhookController, so only Meta gets through.
                        .requestMatchers("/api/whatsapp/webhook").permitAll()
                        // The privacy policy page (Milestone 21): Meta needs its address to put our app "Live".
                        .requestMatchers("/privacy").permitAll()
                        // Only tokens with the "admin" role.
                        .requestMatchers("/api/admin/**").hasAuthority("SCOPE_" + TokenService.ROLE_ADMIN)
                        // Only tokens with the "owner" role. An admin has no
                        // shop, so an admin can't read any shop's orders.
                        .requestMatchers("/api/orders/**", "/api/products/**").hasAuthority("SCOPE_" + TokenService.ROLE_OWNER)
                        // Anything we haven't listed is refused ("deny by default").
                        // A new endpoint stays closed until we add a rule for it.
                        .anyRequest().denyAll())
                // Read "Authorization: Bearer <token>" on each request and check
                // the token's signature and expiry. No token or a bad one -> 401.
                .oauth2ResourceServer(oauth -> oauth.jwt(Customizer.withDefaults()))
                // STATELESS: the server keeps no login session. Every request
                // carries its token, so any copy of the app on AWS can answer it.
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // CSRF protection is for websites that log in with cookies.
                // We use tokens in a header, which a CSRF attack cannot send.
                .csrf(csrf -> csrf.disable());
        return http.build();
    }

    /** The secret key from app.jwt.secret, used with HMAC-SHA256 (HS256). */
    @Bean
    public SecretKey jwtSecretKey(JwtProperties properties) {
        byte[] bytes = properties.secret().getBytes(StandardCharsets.UTF_8);
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    /** Makes (signs) tokens at login. */
    @Bean
    public JwtEncoder jwtEncoder(SecretKey jwtSecretKey) {
        return NimbusJwtEncoder.withSecretKey(jwtSecretKey).build();
    }

    /** Checks tokens on every request. Only HS256 is accepted. */
    @Bean
    public JwtDecoder jwtDecoder(SecretKey jwtSecretKey) {
        return NimbusJwtDecoder.withSecretKey(jwtSecretKey)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
    }

    /**
     * Hashes passwords with BCrypt. Stored hashes look like "{bcrypt}$2a$10$...".
     * The "{bcrypt}" prefix lets us move to a stronger method later without
     * breaking existing passwords.
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }
}
