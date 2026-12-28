package com.projecta.orderservice.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private ShopOwnerRepository repository;

    @Mock
    private TokenService tokenService;

    @Mock
    private RefreshTokenService refreshTokens;

    private final PasswordEncoder passwordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    private AuthService service;
    private ShopOwner owner;

    @BeforeEach
    void setUp() {
        service = new AuthService(repository, passwordEncoder, tokenService, refreshTokens);
        owner = new ShopOwner(1L, "owner", passwordEncoder.encode("right-password"), Instant.now());
        org.springframework.test.util.ReflectionTestUtils.setField(owner, "id", 7L);
    }

    private void tokensWork() {
        when(tokenService.createToken(owner)).thenReturn(new LoginResponse("abc", "Bearer", 900));
        when(refreshTokens.issue(7L)).thenReturn("refresh-1");
        when(refreshTokens.lifetime()).thenReturn(Duration.ofDays(30));
    }

    @Test
    void rightPasswordReturnsAccessAndRefreshToken() {
        when(repository.findByUsername("owner")).thenReturn(Optional.of(owner));
        tokensWork();

        assertThat(service.login(new LoginRequest("owner", "right-password")))
                .isEqualTo(new LoginResponse("abc", "Bearer", 900, "refresh-1", 2_592_000L)); // 30 days
    }

    @Test
    void changePasswordNeedsTheCurrentOne() {
        when(repository.findById(7L)).thenReturn(Optional.of(owner));

        assertThatThrownBy(() -> service.changePassword(7L,
                new ChangePasswordRequest("wrong-password", "a-brand-new-password")))
                .isInstanceOf(WrongCurrentPasswordException.class);
        verify(refreshTokens, never()).revokeAll(7L);
    }

    @Test
    void newPasswordMustBeDifferentAndNotContainTheUsername() {
        when(repository.findById(7L)).thenReturn(Optional.of(owner));

        assertThatThrownBy(() -> service.changePassword(7L, new ChangePasswordRequest("right-password", "right-password")))
                .isInstanceOf(WeakPasswordException.class).hasMessageContaining("different");
        assertThatThrownBy(() -> service.changePassword(7L, new ChangePasswordRequest("right-password", "my-Owner-password")))
                .isInstanceOf(WeakPasswordException.class).hasMessageContaining("username");
    }

    @Test
    void changePasswordStoresNewHashAndEndsAllSessions() {
        when(repository.findById(7L)).thenReturn(Optional.of(owner));
        tokensWork();

        LoginResponse response = service.changePassword(7L,
                new ChangePasswordRequest("right-password", "a-brand-new-password"));

        assertThat(passwordEncoder.matches("a-brand-new-password", owner.getPasswordHash())).isTrue();
        verify(refreshTokens).revokeAll(7L);
        assertThat(response.refreshToken()).isEqualTo("refresh-1"); // this device stays logged in
    }

    @Test
    void wrongPasswordIsRejected() {
        when(repository.findByUsername("owner")).thenReturn(Optional.of(owner));

        assertThatThrownBy(() -> service.login(new LoginRequest("owner", "wrong")))
                .isInstanceOf(InvalidLoginException.class);
        verify(tokenService, never()).createToken(owner);
    }

    @Test
    void unknownUserGetsTheSameError() {
        when(repository.findByUsername("nobody")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.login(new LoginRequest("nobody", "x")))
                .isInstanceOf(InvalidLoginException.class)
                .hasMessage("Invalid username or password");
    }

    @Test
    void passwordIsStoredAsBcryptHash() {
        assertThat(owner.getPasswordHash()).startsWith("{bcrypt}").doesNotContain("right-password");
    }
}
