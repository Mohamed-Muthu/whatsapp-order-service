package com.projecta.orderservice.whatsapp;

import java.time.Clock;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Counts how many messages one customer sent to one shop in the current
 * minute, in Redis, and says whether we should still answer.
 *
 * How the counting works ("fixed window"):
 *   key   = "ratelimit:wa:{shopId}:{phone}:{minute number}"
 *   value = how many messages in that minute
 * Each message does INCR on the key (Redis adds 1 and returns the new count
 * in one step, so two messages arriving at the same moment are both counted).
 * A new minute means a new key, so the count starts from 0 again. Old keys
 * delete themselves after 2 minutes (EXPIRE), so Redis doesn't fill up.
 */
@Component
public class CustomerRateLimiter {

    /** What to do with a message. */
    public enum Decision {
        /** Under the limit: handle it as usual. */
        ALLOW,
        /** The first message over the limit: tell the customer once to slow down. */
        WARN,
        /** Further messages over the limit: no reply at all. */
        BLOCK
    }

    private static final Logger log = LoggerFactory.getLogger(CustomerRateLimiter.class);
    private static final Duration KEY_LIFETIME = Duration.ofMinutes(2);

    private final StringRedisTemplate redis;
    private final Clock clock;
    private final int perMinute;

    public CustomerRateLimiter(StringRedisTemplate redis, Clock clock,
                               @Value("${app.whatsapp.max-messages-per-minute:20}") int perMinute) {
        this.redis = redis;
        this.clock = clock;
        this.perMinute = perMinute;
    }

    public Decision check(Long shopId, String customerPhone) {
        long minute = clock.millis() / 60_000;
        String key = "ratelimit:wa:" + shopId + ":" + customerPhone + ":" + minute;
        long count;
        try {
            Long result = redis.opsForValue().increment(key);
            redis.expire(key, KEY_LIFETIME);
            count = result == null ? 0 : result;
        } catch (RuntimeException e) {
            // Redis is down. Rather answer a few too many messages than none
            // at all: real customers matter more than a perfect limit.
            log.warn("Rate limit check skipped, Redis not reachable: {}", e.getMessage());
            return Decision.ALLOW;
        }
        if (count <= perMinute) {
            return Decision.ALLOW;
        }
        if (count == perMinute + 1) {
            log.warn("Customer {} of shop {} sent more than {} messages this minute; replies paused",
                    customerPhone, shopId, perMinute);
            return Decision.WARN;
        }
        return Decision.BLOCK;
    }

    public int perMinute() {
        return perMinute;
    }
}
