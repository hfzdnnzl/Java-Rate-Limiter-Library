package com.finology.ratelimiter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SlidingWindowLogRateLimiterTest {

    private static final long WINDOW_MS = 1_000;
    private static final int MAX_REQUESTS = 5;

    private SlidingWindowLogRateLimiter rateLimiter;

    @BeforeEach
    void setUp() {
        rateLimiter = new SlidingWindowLogRateLimiter(WINDOW_MS, MAX_REQUESTS);
    }

    // ── Basic allow / deny ──────────────────────────────────────────────

    @Test
    void shouldAllowUpToLimit() {
        String user = "alice";
        for (int i = 0; i < MAX_REQUESTS; i++) {
            assertTrue(rateLimiter.allowRequest(user),
                    "Request " + (i + 1) + " should be allowed");
        }
    }

    @Test
    void shouldDenyExcessRequests() {
        String user = "bob";
        for (int i = 0; i < MAX_REQUESTS; i++) {
            rateLimiter.allowRequest(user);
        }
        assertFalse(rateLimiter.allowRequest(user), "Request beyond limit should be denied");
    }

    // ── getRetryAfterMs ─────────────────────────────────────────────────

    @Test
    void retryAfterShouldBeZeroWhenUnderLimit() {
        assertEquals(0L, rateLimiter.getRetryAfterMs("carol"));
    }

    @Test
    void retryAfterShouldBePositiveWhenOverLimit() {
        String user = "dave";
        for (int i = 0; i < MAX_REQUESTS; i++) {
            rateLimiter.allowRequest(user);
        }
        assertTrue(rateLimiter.getRetryAfterMs(user) > 0,
                "Retry-after should be positive when at capacity");
    }

    @Test
    void retryAfterShouldReturnToZeroAfterWindowSlides() throws InterruptedException {
        String user = "eve";
        for (int i = 0; i < MAX_REQUESTS; i++) {
            rateLimiter.allowRequest(user);
        }
        assertFalse(rateLimiter.allowRequest(user));

        // Wait for the window to fully pass
        Thread.sleep(WINDOW_MS + 50);

        assertEquals(0L, rateLimiter.getRetryAfterMs(user),
                "Retry-after should be 0 after the window expires");
    }

    // ── Window sliding ──────────────────────────────────────────────────

    @Test
    void shouldAllowRequestsAfterWindowExpires() throws InterruptedException {
        String user = "frank";
        for (int i = 0; i < MAX_REQUESTS; i++) {
            rateLimiter.allowRequest(user);
        }
        assertFalse(rateLimiter.allowRequest(user));

        Thread.sleep(WINDOW_MS + 50);

        assertTrue(rateLimiter.allowRequest(user),
                "Should allow again after window expires");
    }

    @Test
    void shouldSlideWindowGradually() throws InterruptedException {
        // Send MAX_REQUESTS spaced 100ms apart in a 1000ms window
        // After the first one expires, one slot opens up
        String user = "grace";
        long start = System.currentTimeMillis();

        for (int i = 0; i < MAX_REQUESTS; i++) {
            assertTrue(rateLimiter.allowRequest(user));
            Thread.sleep(100);
        }

        // Now at capacity — oldest request is ~400ms old, will expire in ~600ms
        assertFalse(rateLimiter.allowRequest(user));

        // Wait for the first request to fall out (approx 600ms left + buffer)
        Thread.sleep(650);

        assertTrue(rateLimiter.allowRequest(user),
                "One slot should open after the oldest entry expires");
    }

    // ── Per-user isolation ──────────────────────────────────────────────

    @Test
    void usersShouldBeIndependent() {
        String userA = "alice";
        String userB = "bob";

        // Exhaust user A's limit
        for (int i = 0; i < MAX_REQUESTS; i++) {
            rateLimiter.allowRequest(userA);
        }
        assertFalse(rateLimiter.allowRequest(userA));

        // User B should be unaffected
        for (int i = 0; i < MAX_REQUESTS; i++) {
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
        int totalRequests = threadCount * requestsPerThread;

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        AtomicInteger allowed = new AtomicInteger(0);

        CountDownLatch latch = new CountDownLatch(1);

        for (int t = 0; t < threadCount; t++) {
            executor.submit(() -> {
                try {
                    latch.await(); // all threads start at once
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

        latch.countDown(); // fire!
        executor.shutdown();
        executor.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS);

        // At most MAX_REQUESTS should be allowed
        assertTrue(allowed.get() <= MAX_REQUESTS,
                "Allowed " + allowed.get() + " but max is " + MAX_REQUESTS);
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
                for (int i = 0; i < MAX_REQUESTS; i++) {
                    if (rateLimiter.allowRequest(user)) {
                        totalAllowed.incrementAndGet();
                    }
                }
            });
        }

        latch.countDown();
        executor.shutdown();
        executor.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS);

        // Each of the 8 users should get exactly MAX_REQUESTS approvals
        assertEquals(threadCount * MAX_REQUESTS, totalAllowed.get());
    }

    // ── Constructor validation ──────────────────────────────────────────

    @Test
    void shouldRejectInvalidWindowSize() {
        assertThrows(IllegalArgumentException.class,
                () -> new SlidingWindowLogRateLimiter(0, 10));
        assertThrows(IllegalArgumentException.class,
                () -> new SlidingWindowLogRateLimiter(-1, 10));
    }

    @Test
    void shouldRejectInvalidMaxRequests() {
        assertThrows(IllegalArgumentException.class,
                () -> new SlidingWindowLogRateLimiter(1000, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new SlidingWindowLogRateLimiter(1000, -5));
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
        SlidingWindowLogRateLimiter defaultLimiter = new SlidingWindowLogRateLimiter();
        for (int i = 0; i < 100; i++) {
            assertTrue(defaultLimiter.allowRequest("defaultUser"));
        }
        assertFalse(defaultLimiter.allowRequest("defaultUser"));
    }

    // ── Empty string userId ─────────────────────────────────────────────

    @Test
    void shouldHandleEmptyUserId() {
        assertTrue(rateLimiter.allowRequest(""));
        for (int i = 0; i < MAX_REQUESTS - 1; i++) {
            rateLimiter.allowRequest("");
        }
        assertFalse(rateLimiter.allowRequest(""));
    }
}
