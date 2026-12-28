package com.projecta.orderservice.health;

import java.time.Instant;

/**
 * The JSON body returned by GET /api/health.
 *
 * A Java record is a short way to write an immutable data class:
 * Java creates the constructor, getters, equals and toString for us.
 */
public record HealthResponse(String status, String service, Instant timestamp) {
}
