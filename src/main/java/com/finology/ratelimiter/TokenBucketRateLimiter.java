package com.finology.ratelimiter;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A thread-safe rate limiter that uses the Token Bucket algorithm.
 * <p>
 * Each user has a bucket with a fixed capacity of tokens. Tokens are
 * added at a constant rate (refill rate) up to the bucket capacity.
 * Each request consumes one token. If no tokens are available, the
 * request is denied.
 * <p>
 * Memory usage is O(1) per user — only the current token count and
 * last refill timestamp are stored, regardless of request volume.
 * <p>
 * Refilling is performed lazily on each request: elapsed time is
 * calculated and tokens are added proportionally, avoiding the need
 * for a background scheduler.
 */
public class TokenBucketRateLimiter implements RateLimiter {

    private final long windowSizeMs;
    private final int capacity;
    private final double tokensPerMs;
    private final ConcurrentHashMap<String, BucketState> userBuckets;

    /**
     * Creates a token bucket rate limiter.
     *
     * @param windowSizeMs the refill window — {@code capacity} tokens are
     *                     replenished over this duration (must be > 0)
     * @param capacity     the maximum number of tokens the bucket can hold,
     *                     and the number refilled over each window (must be > 0)
     */
    public TokenBucketRateLimiter(long windowSizeMs, int capacity) {
        if (windowSizeMs <= 0) {
            throw new IllegalArgumentException("windowSizeMs must be positive, got: " + windowSizeMs);
        }
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive, got: " + capacity);
        }
        this.windowSizeMs = windowSizeMs;
        this.capacity = capacity;
        this.tokensPerMs = (double) capacity / windowSizeMs;
        this.userBuckets = new ConcurrentHashMap<>();
    }

    /**
     * Convenience constructor for the common case: 100 requests per 60 seconds.
     */
    public TokenBucketRateLimiter() {
        this(60_000L, 100);
    }

    @Override
    public boolean allowRequest(String userId) {
        Objects.requireNonNull(userId, "userId must not be null");
        long now = System.currentTimeMillis();

        boolean[] allowed = {false};

        userBuckets.compute(userId, (key, state) -> {
            BucketState current = (state == null)
                    ? new BucketState(capacity, now)
                    : refill(state, now);

            if (current.tokens >= 1.0) {
                current = new BucketState(current.tokens - 1.0, current.lastRefill);
                allowed[0] = true;
            }

            return current;
        });

        return allowed[0];
    }

    @Override
    public long getRetryAfterMs(String userId) {
        Objects.requireNonNull(userId, "userId must not be null");
        long now = System.currentTimeMillis();

        BucketState state = userBuckets.compute(userId, (key, existing) -> {
            if (existing == null) {
                return null; // no history → no wait
            }
            return refill(existing, now);
        });

        if (state == null || state.tokens >= 1.0) {
            return 0L;
        }

        // Time needed to accumulate at least 1 token
        double tokensNeeded = 1.0 - state.tokens;
        long waitMs = (long) Math.ceil(tokensNeeded / tokensPerMs);
        return Math.max(waitMs, 0L);
    }

    // ── Internal helpers ────────────────────────────────────────────────

    /**
     * Lazily refills tokens based on elapsed time since the last refill.
     */
    private BucketState refill(BucketState state, long now) {
        long elapsed = now - state.lastRefill;
        if (elapsed <= 0) {
            return state;
        }
        double newTokens = Math.min(capacity, state.tokens + elapsed * tokensPerMs);
        return new BucketState(newTokens, now);
    }

    // ── Testing support ─────────────────────────────────────────────────

    /**
     * Returns the current token count for the given user.
     * Intended for testing and introspection only.
     */
    double getCurrentTokens(String userId) {
        BucketState state = userBuckets.get(userId);
        return (state == null) ? capacity : state.tokens;
    }

    // ── Bucket state (immutable value object) ───────────────────────────

    private static final class BucketState {
        final double tokens;
        final long lastRefill;

        BucketState(double tokens, long lastRefill) {
            this.tokens = tokens;
            this.lastRefill = lastRefill;
        }
    }
}
