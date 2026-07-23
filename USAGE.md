# Rate Limiter — Usage Manual

## Overview

This library provides a distributed-friendly rate limiter with two pluggable algorithms behind a common `RateLimiter` interface.

```
┌─────────────────────────────────┐
│         RateLimiter             │  (interface)
├─────────────────────────────────┤
│ boolean allowRequest(userId)    │
│ long    getRetryAfterMs(userId) │
└────────────┬────────────────────┘
             │ implements
     ┌───────┴───────┐
     ▼               ▼
┌────────────┐ ┌──────────────┐
│ TokenBucket│ │SlidingWindow │
│RateLimiter │ │LogRateLimiter│
└────────────┘ └──────────────┘
```

---

## 1. Adding the Dependency

If this library is published to a Maven repo (local or remote):

```xml
<dependency>
    <groupId>com.finology</groupId>
    <artifactId>rate-limiter</artifactId>
    <version>1.0.0</version>
</dependency>
```

Or install locally first:

```bash
mvn clean install
```

Then the dependency above works in any other project on the same machine.

---

## 2. Basic Usage

### 2.1 Pick an implementation

```java
// 100 requests per 60 seconds (default)
RateLimiter limiter = new TokenBucketRateLimiter();

// Or custom: 10 requests per 1 second
RateLimiter limiter = new TokenBucketRateLimiter(1_000, 10);

// Or use Sliding Window Log instead
RateLimiter limiter = new SlidingWindowLogRateLimiter(60_000, 100);
```

### 2.2 Guard an API endpoint (Spring Boot example)

```java
@RestController
public class ApiController {

    private final RateLimiter rateLimiter = new TokenBucketRateLimiter();

    @GetMapping("/api/resource")
    public ResponseEntity<?> getResource(
            @RequestHeader("X-User-Id") String userId) {

        if (!rateLimiter.allowRequest(userId)) {
            long retryAfterMs = rateLimiter.getRetryAfterMs(userId);
            return ResponseEntity
                    .status(429)  // Too Many Requests
                    .header("Retry-After", String.valueOf(retryAfterMs / 1000))
                    .header("X-RateLimit-Reset", String.valueOf(retryAfterMs))
                    .build();
        }

        // Process the request normally
        return ResponseEntity.ok("Hello, " + userId);
    }
}
```

---

## 3. Plain Java (No Framework)

```java
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.net.InetSocketAddress;

public class RateLimitedServer {

    private static final RateLimiter limiter = new TokenBucketRateLimiter();

    public static void main(String[] args) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(8080), 0);
        server.createContext("/api/resource", exchange -> {
            String userId = exchange.getRequestHeaders()
                    .getFirst("X-User-Id");

            if (userId == null || !limiter.allowRequest(userId)) {
                long retryAfter = limiter.getRetryAfterMs(userId);
                exchange.getResponseHeaders().add("Retry-After",
                        String.valueOf(retryAfter / 1000));
                exchange.sendResponseHeaders(429, -1);
                return;
            }

            String response = "Hello, " + userId;
            exchange.sendResponseHeaders(200, response.length());
            exchange.getResponseBody().write(response.getBytes());
            exchange.close();
        });
        server.setExecutor(null);
        server.start();
        System.out.println("Server running on port 8080");
    }
}
```

---

## 4. Using as a Servlet Filter

```java
@WebFilter("/api/*")
public class RateLimitFilter implements Filter {

    private final RateLimiter rateLimiter = new TokenBucketRateLimiter();

    @Override
    public void doFilter(ServletRequest request,
                         ServletResponse response,
                         FilterChain chain)
            throws IOException, ServletException {

        HttpServletRequest httpReq = (HttpServletRequest) request;
        HttpServletResponse httpRes = (HttpServletResponse) response;
        String userId = httpReq.getHeader("X-User-Id");

        if (userId == null) {
            httpRes.sendError(400, "Missing X-User-Id header");
            return;
        }

        if (!rateLimiter.allowRequest(userId)) {
            long retryAfter = rateLimiter.getRetryAfterMs(userId);
            httpRes.setHeader("Retry-After", String.valueOf(retryAfter / 1000));
            httpRes.sendError(429, "Too Many Requests");
            return;
        }

        chain.doFilter(request, response);
    }
}
```

---

## 5. Configuration Best Practices

### Choosing parameters

| Scenario | `windowSizeMs` | `capacity` | Effective limit |
|---|---|---|---|
| General API | 60,000 | 100 | 100 req/min |
| High-traffic | 1,000 | 10 | 10 req/sec |
| Strict SLA | 60,000 | 30 | 30 req/min |
| Login endpoint | 60,000 | 5 | 5 req/min (brute-force protection) |

### Using the no-arg constructor

```java
// Both default to 100 requests per 60 seconds
RateLimiter a = new TokenBucketRateLimiter();
RateLimiter b = new SlidingWindowLogRateLimiter();
```

---

## 6. Algorithm Decision Guide

**Use Token Bucket when:**
- Memory is a concern (O(1) per user)
- You want to allow short bursts then smooth out
- You expect many concurrent users
- Example: general API gateway, product catalog API

**Use Sliding Window Log when:**
- You need **exact** per-window counting (no approximation)
- User count is low or moderate
- Strict SLA: "no more than X requests in any rolling minute"
- Example: billing API, voting system, token issuance

---

## 7. Thread Safety

Both implementations are fully thread-safe using `ConcurrentHashMap.compute()`. You can share a single `RateLimiter` instance across all threads:

```java
// Thread-safe — one instance for the whole app
public class AppConfig {
    public static final RateLimiter rateLimiter =
            new TokenBucketRateLimiter();
}
```

---

## 8. Testing Against the Rate Limiter

The library comes with built-in tests you can run:

```bash
mvn test
```

If you're building an API on top, here's how you'd test the integration:

```java
@Test
void testApiRateLimiting() {
    RateLimiter limiter = new TokenBucketRateLimiter(1_000, 3);

    // First 3 requests pass
    assertTrue(limiter.allowRequest("alice"));
    assertTrue(limiter.allowRequest("alice"));
    assertTrue(limiter.allowRequest("alice"));

    // 4th is denied
    assertFalse(limiter.allowRequest("alice"));
    assertTrue(limiter.getRetryAfterMs("alice") > 0);
}
```

---

## 9. Distributed Setup (Production)

For multi-server deployments, see [`TRADE-OFFS.md`](TRADE-OFFS.md) — the recommendation is **Redis + Token Bucket** using Lua scripts for atomic operations.
