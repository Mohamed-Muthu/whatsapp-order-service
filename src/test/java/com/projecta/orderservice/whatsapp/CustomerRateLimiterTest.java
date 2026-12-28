package com.projecta.orderservice.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import com.projecta.orderservice.whatsapp.CustomerRateLimiter.Decision;

/** The limiter's rules, with Redis replaced by a mock. */
@ExtendWith(MockitoExtension.class)
class CustomerRateLimiterTest {

    // 10:05:30 -> minute number 1797932730000 / 60000 = 29965545
    private static final Instant NOW = Instant.parse("2026-12-23T10:05:30Z");
    private static final String KEY = "ratelimit:wa:1:919800000001:" + NOW.toEpochMilli() / 60_000;

    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;

    private CustomerRateLimiter limiter;

    @BeforeEach
    void setUp() {
        limiter = new CustomerRateLimiter(redis, Clock.fixed(NOW, ZoneOffset.UTC), 3);
    }

    @Test
    void allowsUpToTheLimitThenWarnsOnceThenBlocks() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.increment(KEY)).thenReturn(1L, 3L, 4L, 5L);

        assertThat(limiter.check(1L, "919800000001")).isEqualTo(Decision.ALLOW);
        assertThat(limiter.check(1L, "919800000001")).isEqualTo(Decision.ALLOW); // 3rd = the limit
        assertThat(limiter.check(1L, "919800000001")).isEqualTo(Decision.WARN);  // 4th
        assertThat(limiter.check(1L, "919800000001")).isEqualTo(Decision.BLOCK); // 5th
        verify(redis, org.mockito.Mockito.times(4)).expire(KEY, Duration.ofMinutes(2));
    }

    @Test
    void redisDownMeansAllow() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.increment(anyString())).thenThrow(new RedisConnectionFailureException("down"));

        assertThat(limiter.check(1L, "919800000001")).isEqualTo(Decision.ALLOW);
    }
}
