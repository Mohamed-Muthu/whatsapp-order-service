package com.projecta.orderservice.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Logins, staying logged in, logging out and changing the password, for shop owners. */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final ShopOwnerRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;
    private final RefreshTokenService refreshTokens;
    private final String dummyHash;

    public AuthService(ShopOwnerRepository repository, PasswordEncoder passwordEncoder,
                       TokenService tokenService, RefreshTokenService refreshTokens) {
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
        this.tokenService = tokenService;
        this.refreshTokens = refreshTokens;
        this.dummyHash = passwordEncoder.encode("not-a-real-password");
    }

    @Transactional
    public LoginResponse login(LoginRequest request) {
        ShopOwner owner = repository.findByUsername(request.username()).orElse(null);

        // Checking a BCrypt hash is slow on purpose (about 0.1 s). If we skipped
        // it for unknown usernames, an attacker could time the answer to learn
        // which usernames exist. So we always check against SOME hash.
        String hash = owner != null ? owner.getPasswordHash() : dummyHash;
        boolean passwordMatches = passwordEncoder.matches(request.password(), hash);

        if (owner == null || !passwordMatches) {
            throw new InvalidLoginException();
        }
        return tokensFor(owner);
    }

    /** Swaps a refresh token for a new access token AND a new refresh token. */
    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public LoginResponse refresh(String refreshToken) {
        Long ownerId = refreshTokens.use(refreshToken);
        ShopOwner owner = repository.findById(ownerId).orElseThrow(InvalidRefreshTokenException::new);
        return tokensFor(owner);
    }

    @Transactional
    public void logout(String refreshToken) {
        refreshTokens.revoke(refreshToken);
    }

    /**
     * Changes the password and ends every other session. The device that
     * changed it gets fresh tokens, so the owner stays logged in there.
     */
    @Transactional
    public LoginResponse changePassword(Long ownerId, ChangePasswordRequest request) {
        ShopOwner owner = repository.findById(ownerId).orElseThrow(InvalidLoginException::new);
        // Ask for the current password: someone who picks up an unlocked
        // phone must not be able to lock the real owner out.
        if (!passwordEncoder.matches(request.currentPassword(), owner.getPasswordHash())) {
            throw new WrongCurrentPasswordException();
        }
        if (request.newPassword().equals(request.currentPassword())) {
            throw new WeakPasswordException("The new password must be different from the current one");
        }
        if (request.newPassword().toLowerCase().contains(owner.getUsername().toLowerCase())) {
            throw new WeakPasswordException("The new password must not contain your username");
        }
        owner.changePassword(passwordEncoder.encode(request.newPassword()));
        int ended = refreshTokens.revokeAll(ownerId);
        log.info("Owner {} changed their password; ended {} session(s)", ownerId, ended);
        return tokensFor(owner);
    }

    private LoginResponse tokensFor(ShopOwner owner) {
        return tokenService.createToken(owner)
                .withRefreshToken(refreshTokens.issue(owner.getId()), refreshTokens.lifetime().toSeconds());
    }
}
