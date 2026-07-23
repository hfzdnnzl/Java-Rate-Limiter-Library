package com.finology.ratelimiter;

/**
 * Contract for a distributed-friendly rate limiter.
 * <p>
 * Each implementation tracks request counts per user within a time window
 * and must be thread-safe. No external libraries are used — pure Java only.
 */
public interface RateLimiter {

    /**
     * Checks if a request from the given user is allowed under the rate limit.
     *
     * @param userId the identifier of the user making the request
     * @return {@code true} if the request is within the rate limit, {@code false} otherwise
     */
    boolean allowRequest(String userId);

    /**
     * Returns the number of milliseconds the given user must wait before their
     * next request is guaranteed to be allowed (assuming no other requests intervene).
     *
     * @param userId the identifier of the user
     * @return milliseconds until the next slot opens, or {@code 0} if the user is
     *         currently under the limit
     */
    long getRetryAfterMs(String userId);
}
