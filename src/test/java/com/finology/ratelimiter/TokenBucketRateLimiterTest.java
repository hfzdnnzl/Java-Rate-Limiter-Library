package com.finology.ratelimiter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class TokenBucketRateLimiterTest {

    private static final long WINDOW_MS = 1_000;
    private static final int CAPACITY = 5;

    private TokenBucketRateLimiter rateLimiter;

    @BeforeEach
    void setUp() {
        rateLimiter = new TokenBucketRateLimiter(WINDOW_MS, CAPACITY);
    }

    // ── Basic allow / deny ──────────────────────────────────────────────

    @Test
    void shouldAllowUpToCapacity() {
        String user = "alice";
        for (int i = 0; i < CAPACITY; i++) {
            assertTrue(rateLimiter.allowRequest(user),
                    "Request " + (i + 1) + " should be allowed");
        }
    }

    @Test
    void shouldDenyWhenBucketEmpty() {
        String user = "bob";
        for (int i = 0; i < CAPACITY; i++) {
            rateLimiter.allowRequest(user);
        }
        assertFalse(rateLimiter.allowRequest(user), "Request beyond capacity should be denied");
    }

    // ── Refill over time ────────────────────────────────────────────────

    @Test
    void shouldRefillTokensOverTime() throws InterruptedException {
        String user = "carol";

        // Exhaust the bucket
        for (int i = 0; i < CAPACITY; i++) {
            rateLimiter.allowRequest(user);
        }
        assertFalse(rateLimiter.allowRequest(user));

        // Wait for half the window — should refill about half the tokens
        Thread.sleep(WINDOW_MS / 2 + 50);

        // Should allow at least 2 requests now
        assertTrue(rateLimiter.allowRequest(user));
        assertTrue(rateLimiter.allowRequest(user));
    }

    @Test
    void shouldRefillToFullCapacity() throws InterruptedException {
        String user = "dave";

        // Exhaust
        for (int i = 0; i < CAPACITY; i++) {
            rateLimiter.allowRequest(user);
        }
        assertFalse(rateLimiter.allowRequest(user));

        // Wait for full window
        Thread.sleep(WINDOW_MS + 50);

        // Bucket should be full again
        for (int i = 0; i < CAPACITY; i++) {
            assertTrue(rateLimiter.allowRequest(user),
                    "Request " + (i + 1) + " should be allowed after full refill");
        }
    }

    @Test
    void bucketShouldNotExceedCapacity() throws InterruptedException {
        String user = "eve";

        // Use one token, then wait — should cap at CAPACITY
        assertTrue(rateLimiter.allowRequest(user));
        assertEquals(CAPACITY - 1, rateLimiter.getCurrentTokens(user), 0.01);

        Thread.sleep(WINDOW_MS + 50);

        // Trigger lazy refill — bucket should be full (CAPACITY tokens)
        // Consume all CAPACITY tokens
        for (int i = 0; i < CAPACITY; i++) {
            assertTrue(rateLimiter.allowRequest(user),
                    "Request " + (i + 1) + " after refill should be allowed");
        }
        // The bucket should be empty now
        assertFalse(rateLimiter.allowRequest(user),
                "Should not exceed capacity even after long wait");
    }

    // ── Burst handling ──────────────────────────────────────────────────

    @Test
    void shouldAllowBurstUpToCapacity() {
        // User can consume all tokens in quick succession
        String user = "frank";
        for (int i = 0; i < CAPACITY; i++) {
            assertTrue(rateLimiter.allowRequest(user));
        }
        assertFalse(rateLimiter.allowRequest(user));
    }

    // ── getRetryAfterMs ─────────────────────────────────────────────────

    @Test
    void retryAfterShouldBeZeroWhenTokensAvailable() {
        assertEquals(0L, rateLimiter.getRetryAfterMs("grace"));
    }

    @Test
    void retryAfterShouldBePositiveWhenEmpty() {
        String user = "heidi";
        for (int i = 0; i < CAPACITY; i++) {
            rateLimiter.allowRequest(user);
        }
        assertTrue(rateLimiter.getRetryAfterMs(user) > 0,
                "Retry-after should be positive when bucket is empty");
    }

    @Test
    void retryAfterShouldReturnToZeroAfterRefill() throws InterruptedException {
        String user = "ivan";
        for (int i = 0; i < CAPACITY; i++) {
            rateLimiter.allowRequest(user);
        }

        Thread.sleep(WINDOW_MS + 50);

        assertEquals(0L, rateLimiter.getRetryAfterMs(user),
                "Retry-after should be 0 after tokens are refilled");
    }

    // ── Per-user isolation ──────────────────────────────────────────────

    @Test
    void usersShouldBeIndependent() {
        String userA = "alice";
        String userB = "bob";

        for (int i = 0; i < CAPACITY; i++) {
            rateLimiter.allowRequest(userA);
        }
        assertFalse(rateLimiter.allowRequest(userA));

        // User B should have a full bucket
        for (int i = 0; i < CAPACITY; i++) {
            assertTrue(rateLimiter.allowRequest(userB),
                    "User B request " + (i + 1) + " should be allowed");
        }
    }

    // ── Thread safety ───────────────────────────────────────────────────

    @Test
    void shouldBeThreadSafe() throws InterruptedException {
        String user = "threadUser";
        int threadCount = 10;
        int requestsPerThread = 20;

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        AtomicInteger allowed = new AtomicInteger(0);
        CountDownLatch latch = new CountDownLatch(1);

        for (int t = 0; t < threadCount; t++) {
            executor.submit(() -> {
                try {
                    latch.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                for (int i = 0; i < requestsPerThread; i++) {
                    if (rateLimiter.allowRequest(user)) {
                        allowed.incrementAndGet();
                    }
                }
            });
        }

        latch.countDown();
        executor.shutdown();
        executor.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS);

        // At most CAPACITY should be allowed initially (no wait)
        assertTrue(allowed.get() <= CAPACITY,
                "Allowed " + allowed.get() + " but capacity is " + CAPACITY);
    }

    @Test
    void concurrentUsersShouldNotInterfere() throws InterruptedException {
        int threadCount = 8;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        AtomicInteger totalAllowed = new AtomicInteger(0);
        CountDownLatch latch = new CountDownLatch(1);

        for (int t = 0; t < threadCount; t++) {
            String user = "user-" + t;
            executor.submit(() -> {
                try {
                    latch.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                for (int i = 0; i < CAPACITY; i++) {
                    if (rateLimiter.allowRequest(user)) {
                        totalAllowed.incrementAndGet();
                    }
                }
            });
        }

        latch.countDown();
        executor.shutdown();
        executor.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS);

        assertEquals(threadCount * CAPACITY, totalAllowed.get());
    }

    // ── Constructor validation ──────────────────────────────────────────

    @Test
    void shouldRejectInvalidWindowSize() {
        assertThrows(IllegalArgumentException.class,
                () -> new TokenBucketRateLimiter(0, 10));
        assertThrows(IllegalArgumentException.class,
                () -> new TokenBucketRateLimiter(-1, 10));
    }

    @Test
    void shouldRejectInvalidCapacity() {
        assertThrows(IllegalArgumentException.class,
                () -> new TokenBucketRateLimiter(1000, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new TokenBucketRateLimiter(1000, -5));
    }

    // ── Null safety ─────────────────────────────────────────────────────

    @Test
    void shouldRejectNullUserId() {
        assertThrows(NullPointerException.class, () -> rateLimiter.allowRequest(null));
        assertThrows(NullPointerException.class, () -> rateLimiter.getRetryAfterMs(null));
    }

    // ── Default constructor ─────────────────────────────────────────────

    @Test
    void defaultConstructorShouldUse100PerMinute() {
        TokenBucketRateLimiter defaultLimiter = new TokenBucketRateLimiter();
        for (int i = 0; i < 100; i++) {
            assertTrue(defaultLimiter.allowRequest("defaultUser"));
        }
        assertFalse(defaultLimiter.allowRequest("defaultUser"));
    }

    // ── Empty string userId ─────────────────────────────────────────────

    @Test
    void shouldHandleEmptyUserId() {
        assertTrue(rateLimiter.allowRequest(""));
        for (int i = 0; i < CAPACITY - 1; i++) {
            rateLimiter.allowRequest("");
        }
        assertFalse(rateLimiter.allowRequest(""));
    }
}
