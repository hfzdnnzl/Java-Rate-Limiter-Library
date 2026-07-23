# Rate Limiter

A lightweight, distributed-friendly rate limiter library for API gateways, built in pure Java with no external dependencies. Provides two pluggable algorithms behind a common `RateLimiter` interface.

## Features

- **Pluggable algorithms** — Switch between Sliding Window Log and Token Bucket via the same `RateLimiter` interface
- **Thread-safe** — All implementations use `ConcurrentHashMap` with atomic `compute` operations for safe concurrent access
- **Per-user tracking** — Each user has an independent rate limit window
- **Zero dependencies** — No Guava, no Spring, no Redis client. Pure Java 17+
- **Retry-after support** — Query exactly how long a user must wait before their next request is allowed

## Algorithms

| Algorithm | Accuracy | Memory | Burst Handling | CPU |
|---|---|---|---|---|
| **Sliding Window Log** | Exact — every timestamp is tracked | O(N) per user (N = max requests) | Bursts up to N, then blocks until oldest expires | O(N) pruning per request |
| **Token Bucket** | Approximate — rate averaged via lazy refill | O(1) per user | Bursts up to capacity, then smoothed to refill rate | O(1) per request |

For a detailed comparison, see [TRADE-OFFS.md](./TRADE-OFFS.md).

## Quick Start

### Prerequisites

- Java 17+
- Maven 3.6+

### Build

```bash
mvn clean install
```

### Install locally

```bash
mvn clean install
```

Then add to your project's `pom.xml`:

```xml
<dependency>
    <groupId>com.finology</groupId>
    <artifactId>rate-limiter</artifactId>
    <version>1.0.0</version>
</dependency>
```

## Usage

```java
// 100 requests per 60 seconds (default)
RateLimiter limiter = new TokenBucketRateLimiter();

// Or with custom limits
RateLimiter limiter = new SlidingWindowLogRateLimiter(60_000, 100);

// Guard a request
if (limiter.allowRequest(userId)) {
    // Process request
} else {
    long retryAfterMs = limiter.getRetryAfterMs(userId);
    // Return 429 Too Many Requests
}
```

See [USAGE.md](./USAGE.md) for complete examples including:
- Spring Boot integration
- Plain Java HTTP server
- Servlet filter pattern

## Distributed Design

The current implementations are single-node (in-memory). For multi-server deployments, the documentation in [TRADE-OFFS.md](./TRADE-OFFS.md) covers three distributed strategies:

1. **Centralized Redis** — Shared state via Redis Sorted Sets (Sliding Window Log) or Redis Hashes (Token Bucket) with Lua scripts for atomicity
2. **Consistent Hashing** — Route each user to a specific node; no shared state needed
3. **Hybrid** — Local in-memory rate limiting with periodic sync to a central store

## Project Structure

```
src/
├── main/java/com/finology/ratelimiter/
│   ├── RateLimiter.java               # Core interface
│   ├── TokenBucketRateLimiter.java     # Token Bucket implementation
│   └── SlidingWindowLogRateLimiter.java # Sliding Window Log implementation
└── test/java/com/finology/ratelimiter/
    ├── TokenBucketRateLimiterTest.java
    └── SlidingWindowLogRateLimiterTest.java
```

## Built With

- Java 17
- Maven 3.6+
- JUnit 5.11 (test only)

## License

Internal project — no license specified.
