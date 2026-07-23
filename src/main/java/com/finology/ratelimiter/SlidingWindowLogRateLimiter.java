package com.finology.ratelimiter;

import java.util.Deque;
import java.util.LinkedList;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A thread-safe rate limiter that uses the Sliding Window Log algorithm.
 * <p>
 * For each user, a sorted log of request timestamps is maintained within the
 * configured time window. When a new request arrives, expired entries are
 * pruned and the remaining count is checked against the configured limit.
 * <p>
 * Memory usage is O(N) per user, where N is the maximum number of requests
 * allowed per window. This is the most accurate sliding-window approach since
 * it accounts for every individual request timestamp rather than averaging
 * over coarser buckets.
 */
public class SlidingWindowLogRateLimiter implements RateLimiter {

    private final long windowSizeMs;
    private final int maxRequests;
    private final ConcurrentHashMap<String, Deque<Long>> userLogs;

    /**
     * Creates a rate limiter with the specified window and request limit.
     *
     * @param windowSizeMs the duration of the sliding window in milliseconds (must be > 0)
     * @param maxRequests  the maximum number of requests allowed within the window (must be > 0)
     */
    public SlidingWindowLogRateLimiter(long windowSizeMs, int maxRequests) {
        if (windowSizeMs <= 0) {
            throw new IllegalArgumentException("windowSizeMs must be positive, got: " + windowSizeMs);
        }
        if (maxRequests <= 0) {
            throw new IllegalArgumentException("maxRequests must be positive, got: " + maxRequests);
        }
        this.windowSizeMs = windowSizeMs;
        this.maxRequests = maxRequests;
        this.userLogs = new ConcurrentHashMap<>();
    }

    /**
     * Convenience constructor for the common case: 100 requests per 60 seconds.
     */
    public SlidingWindowLogRateLimiter() {
        this(60_000L, 100);
    }

    @Override
    public boolean allowRequest(String userId) {
        Objects.requireNonNull(userId, "userId must not be null");
        long now = System.currentTimeMillis();

        boolean[] allowed = {false};

        userLogs.compute(userId, (key, existingLog) -> {
            Deque<Long> log = (existingLog == null) ? new LinkedList<>() : existingLog;

            // Prune entries outside the current window
            long windowStart = now - windowSizeMs;
            while (!log.isEmpty() && log.peekFirst() < windowStart) {
                log.pollFirst();
            }

            if (log.size() < maxRequests) {
                log.offerLast(now);
                allowed[0] = true;
            }

            return log;
        });

        return allowed[0];
    }

    @Override
    public long getRetryAfterMs(String userId) {
        Objects.requireNonNull(userId, "userId must not be null");
        long now = System.currentTimeMillis();

        Deque<Long> log = userLogs.compute(userId, (key, existingLog) -> {
            if (existingLog == null) {
                return null; // no history → no wait
            }
            // Prune expired entries
            long windowStart = now - windowSizeMs;
            while (!existingLog.isEmpty() && existingLog.peekFirst() < windowStart) {
                existingLog.pollFirst();
            }
            return existingLog.isEmpty() ? null : existingLog;
        });

        // If no log or log was pruned to empty → under limit
        if (log == null || log.size() < maxRequests) {
            return 0L;
        }

        // The oldest entry is the one that will expire first
        long oldest = log.peekFirst();
        long waitMs = (oldest + windowSizeMs) - now;
        return Math.max(waitMs, 0L);
    }

    // ---- Testing support ----

    /**
     * Returns the current number of tracked entries for the given user.
     * Intended for testing and introspection only.
     */
    int getCurrentLogSize(String userId) {
        Deque<Long> log = userLogs.get(userId);
        return (log == null) ? 0 : log.size();
    }
}
