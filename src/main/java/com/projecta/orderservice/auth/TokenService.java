package com.projecta.orderservice.auth;

import java.time.Clock;
import java.time.Instant;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import com.projecta.orderservice.shop.CurrentShop;

/**
 * Makes a signed JWT for a shop owner.
 *
 * A JWT has three parts: header.claims.signature. The claims say who the
 * owner is and when the token expires. The signature proves WE made it:
 * if anyone changes one letter, the signature no longer matches and the
 * token is rejected. The claims are readable by anyone, so never put a
 * password or other secret in them.
 */
@Service
public class TokenService {

    static final String ISSUER = "order-service";
    public static final String ROLE_OWNER = "owner";
    public static final String ROLE_ADMIN = "admin";

    private final JwtEncoder jwtEncoder;
    private final JwtProperties properties;
    private final Clock clock;

    public TokenService(JwtEncoder jwtEncoder, JwtProperties properties, Clock clock) {
        this.jwtEncoder = jwtEncoder;
        this.properties = properties;
        this.clock = clock;
    }

    /** A token for a shop owner: role "owner" plus their shop. */
    public LoginResponse createToken(ShopOwner owner) {
        JwtClaimsSet claims = baseClaims(owner.getUsername(), ROLE_OWNER)
                .claim("ownerId", owner.getId())
                .claim(CurrentShop.CLAIM, owner.getShopId())  // which shop's data they may see
                .build();
        return sign(claims);
    }

    /** A token for a platform admin: role "admin", and no shop at all. */
    public LoginResponse createAdminToken(String username, Long adminId) {
        JwtClaimsSet claims = baseClaims(username, ROLE_ADMIN)
                .claim("adminId", adminId)
                .build();
        return sign(claims);
    }

    /**
     * The claims every token has.
     *
     * "scope" holds the role. Spring Security reads it automatically and turns
     * "owner" into the permission SCOPE_owner, which SecurityConfig checks.
     */
    private JwtClaimsSet.Builder baseClaims(String subject, String role) {
        Instant now = Instant.now(clock);
        return JwtClaimsSet.builder()
                .issuer(ISSUER)                               // who made the token
                .subject(subject)                             // who it is for
                .issuedAt(now)
                .expiresAt(now.plus(properties.expiry()))     // when it stops working
                .claim("scope", role);                        // what they are allowed to do
    }

    private LoginResponse sign(JwtClaimsSet claims) {
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();

        String token = jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new LoginResponse(token, "Bearer", properties.expiry().toSeconds());
    }
}
