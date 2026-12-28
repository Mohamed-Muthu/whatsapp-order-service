package com.projecta.orderservice.admin;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Body of POST /api/admin/shops: a new shop and its first owner.
 *
 * The username may only use lowercase letters, digits, dots, dashes and
 * underscores, so it is easy to type on a phone and can't contain spaces or
 * look-alike characters. The password must be at least 8 characters.
 */
public record CreateShopRequest(
        @NotBlank @Size(max = 100) String shopName,
        @NotBlank @Size(min = 3, max = 50) @Pattern(regexp = "[a-z0-9._-]+",
                message = "use only lowercase letters, digits, '.', '-' and '_'") String ownerUsername,
        @NotBlank @Size(min = 8, max = 72) String ownerPassword) {
}
