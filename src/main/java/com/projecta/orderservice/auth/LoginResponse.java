package com.projecta.orderservice.auth;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * What login returns. The app sends accessToken back on every request as:
 *   Authorization: Bearer <accessToken>
 * expiresIn is in seconds, so the app knows when to get a new one.
 *
 * Since Milestone 17 an owner's login also returns a refreshToken (and how
 * many seconds it lasts). The app keeps it safely (on iPhone: the Keychain)
 * and uses it at POST /api/auth/refresh instead of asking for the password.
 * Admin logins have no refresh token; null fields are left out of the JSON.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record LoginResponse(String accessToken, String tokenType, long expiresIn,
                            String refreshToken, Long refreshExpiresIn) {

    /** Without a refresh token (admins). */
    public LoginResponse(String accessToken, String tokenType, long expiresIn) {
        this(accessToken, tokenType, expiresIn, null, null);
    }

    public LoginResponse withRefreshToken(String token, long expiresInSeconds) {
        return new LoginResponse(accessToken, tokenType, expiresIn, token, expiresInSeconds);
    }
}
