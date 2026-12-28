package com.projecta.orderservice.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.projecta.orderservice.auth.RefreshToken.RevokeReason;

/**
 * Refresh tokens: long-lived (30 days) "stay logged in" tokens.
 *
 * The access token (JWT) is short-lived (15 minutes) and is sent on every
 * request. When it runs out, the app quietly swaps its refresh token for a
 * new pair at POST /api/auth/refresh. The owner only types the password again
 * after 30 days without using the app, after logging out, or after a
 * password change.
 *
 * Every refresh token works ONCE ("rotation"): using it gives a new one and
 * ends the old one. If an old, already-used token shows up again, someone
 * has a copy of it (a stolen phone backup, for example). We can't tell who
 * is the real owner, so we end ALL of that owner's sessions.
 */
@Service
public class RefreshTokenService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);

    private final RefreshTokenRepository repository;
    private final Clock clock;
    private final Duration lifetime;
    private final SecureRandom random = new SecureRandom();

    public RefreshTokenService(RefreshTokenRepository repository, Clock clock,
                               @Value("${app.auth.refresh-token-lifetime:30d}") Duration lifetime) {
        this.repository = repository;
        this.clock = clock;
        this.lifetime = lifetime;
    }

    /** A new random token for this owner. Only its hash is saved. */
    @Transactional
    public String issue(Long ownerId) {
        // 32 random bytes = 256 bits: impossible to guess.
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = Instant.now(clock);
        repository.save(new RefreshToken(ownerId, hash(token), now, now.plus(lifetime)));
        return token;
    }

    /**
     * Uses a token: ends it and returns its owner, who then gets a new pair.
     *
     * noRollbackFor: when we detect a reused token we end all sessions AND
     * throw. Without this, throwing would undo ending the sessions.
     */
    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public Long use(String token) {
        Instant now = Instant.now(clock);
        RefreshToken stored = repository.findByTokenHash(hash(token))
                .orElseThrow(InvalidRefreshTokenException::new);
        if (stored.wasUsed()) {
            int ended = repository.revokeAllForOwner(stored.getOwnerId(), now, RevokeReason.USED);
            log.warn("Refresh token used twice for owner {}. Possible theft: ended {} session(s)",
                    stored.getOwnerId(), ended);
            throw new InvalidRefreshTokenException();
        }
        if (stored.isRevoked()) {
            // Logged out, or the password changed: just "please log in again".
            throw new InvalidRefreshTokenException();
        }
        if (stored.isExpired(now)) {
            throw new InvalidRefreshTokenException();
        }
        stored.revoke(now, RevokeReason.USED);
        return stored.getOwnerId();
    }

    /** Logout: ends this one session. Unknown tokens are ignored (already logged out). */
    @Transactional
    public void revoke(String token) {
        repository.findByTokenHash(hash(token)).ifPresent(t -> t.revoke(Instant.now(clock), RevokeReason.LOGOUT));
    }

    /** Ends every session of an owner after a password change. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int revokeAll(Long ownerId) {
        return repository.revokeAllForOwner(ownerId, Instant.now(clock), RevokeReason.PASSWORD_CHANGED);
    }

    public Duration lifetime() {
        return lifetime;
    }

    /**
     * SHA-256, not BCrypt. BCrypt is slow on purpose because people choose
     * guessable passwords. Our tokens are 256 random bits, so a fast hash is
     * just as safe, and it lets us look a token up by its hash.
     */
    static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
