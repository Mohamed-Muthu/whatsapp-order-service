package com.projecta.orderservice.admin;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.projecta.orderservice.auth.InvalidLoginException;
import com.projecta.orderservice.auth.LoginRequest;
import com.projecta.orderservice.auth.LoginResponse;
import com.projecta.orderservice.auth.TokenService;

/**
 * Admin login. Works exactly like the owner login (AuthService), but checks
 * the platform_admins table and returns a token with the "admin" role.
 */
@Service
public class AdminAuthService {

    private final PlatformAdminRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;
    private final String dummyHash;

    public AdminAuthService(PlatformAdminRepository repository, PasswordEncoder passwordEncoder,
                            TokenService tokenService) {
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
        this.tokenService = tokenService;
        this.dummyHash = passwordEncoder.encode("not-a-real-password");
    }

    @Transactional(readOnly = true)
    public LoginResponse login(LoginRequest request) {
        PlatformAdmin admin = repository.findByUsername(request.username()).orElse(null);
        // Always check a hash, so unknown usernames take as long as wrong passwords.
        String hash = admin != null ? admin.getPasswordHash() : dummyHash;
        boolean passwordMatches = passwordEncoder.matches(request.password(), hash);

        if (admin == null || !passwordMatches) {
            throw new InvalidLoginException();
        }
        return tokenService.createAdminToken(admin.getUsername(), admin.getId());
    }
}
