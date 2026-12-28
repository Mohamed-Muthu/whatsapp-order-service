package com.projecta.orderservice.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of POST /api/auth/change-password.
 *
 * 12 characters at least: length matters more than odd symbols.
 * 72 at most: BCrypt only looks at the first 72 bytes, so a longer
 * password would silently be cut.
 */
public record ChangePasswordRequest(
        @NotBlank String currentPassword,
        @NotBlank @Size(min = 12, max = 72) String newPassword) {
}
