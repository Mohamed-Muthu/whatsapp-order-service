package com.projecta.orderservice.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RefreshTokenServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");

    @Mock
    private RefreshTokenRepository repository;

    private RefreshTokenService service;

    @BeforeEach
    void setUp() {
        service = new RefreshTokenService(repository, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofDays(30));
    }

    @Test
    void issueSavesOnlyTheHashForThirtyDays() {
        String token = service.issue(7L);

        ArgumentCaptor<RefreshToken> saved = ArgumentCaptor.forClass(RefreshToken.class);
        verify(repository).save(saved.capture());
        assertThat(token).hasSize(43); // 32 random bytes, Base64
        assertThat(saved.getValue().getTokenHash()).isEqualTo(RefreshTokenService.hash(token)).isNotEqualTo(token);
        assertThat(saved.getValue().getExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
    }

    @Test
    void twoTokensAreNeverTheSame() {
        assertThat(service.issue(7L)).isNotEqualTo(service.issue(7L));
    }

    @Test
    void expiredTokenIsRefused() {
        RefreshToken old = new RefreshToken(7L, "h", NOW.minus(Duration.ofDays(31)), NOW.minus(Duration.ofDays(1)));
        when(repository.findByTokenHash(any())).thenReturn(Optional.of(old));

        assertThatThrownBy(() -> service.use("anything")).isInstanceOf(InvalidRefreshTokenException.class);
        verify(repository, never()).revokeAllForOwner(any(), any(), any());
    }

    @Test
    void loggedOutTokenIsRefusedWithoutEndingOtherSessions() {
        RefreshToken loggedOut = new RefreshToken(7L, "h", NOW.minusSeconds(60), NOW.plus(Duration.ofDays(29)));
        loggedOut.revoke(NOW.minusSeconds(30), RefreshToken.RevokeReason.LOGOUT);
        when(repository.findByTokenHash(any())).thenReturn(Optional.of(loggedOut));

        assertThatThrownBy(() -> service.use("anything")).isInstanceOf(InvalidRefreshTokenException.class);
        verify(repository, never()).revokeAllForOwner(any(), any(), any());
    }

    @Test
    void reusedTokenEndsAllSessionsOfTheOwner() {
        RefreshToken used = new RefreshToken(7L, "h", NOW.minusSeconds(60), NOW.plus(Duration.ofDays(29)));
        used.revoke(NOW.minusSeconds(30), RefreshToken.RevokeReason.USED);
        when(repository.findByTokenHash(any())).thenReturn(Optional.of(used));

        assertThatThrownBy(() -> service.use("anything")).isInstanceOf(InvalidRefreshTokenException.class);
        verify(repository).revokeAllForOwner(7L, NOW, RefreshToken.RevokeReason.USED);
    }
}
