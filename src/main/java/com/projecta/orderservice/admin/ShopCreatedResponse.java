package com.projecta.orderservice.admin;

import java.time.Instant;

/**
 * What POST /api/admin/shops answers. It never includes the password:
 * you already know it, and passwords should never travel back over the API.
 */
public record ShopCreatedResponse(Long shopId, String shopName, String ownerUsername, Instant createdAt) {
}
