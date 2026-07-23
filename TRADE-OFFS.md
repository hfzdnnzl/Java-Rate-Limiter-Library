# Algorithm Comparison & Distributed Design

## Sliding Window Log vs. Token Bucket

| Dimension | Sliding Window Log | Token Bucket |
|---|---|---|
| **Accuracy** | **Exact** — every request timestamp is tracked; the count at any instant precisely reflects requests in the last window | **Approximate** — rate is averaged over time via lazy refill; short-term bursts can accumulate up to capacity |
| **Memory** | **O(N) per user** — stores all timestamps within the window (N = max requests per window). For 100 req/min this is negligible, but at higher limits memory grows linearly | **O(1) per user** — only stores the token count (a double) and the last-refill timestamp. Memory is constant regardless of request volume |
| **Burst handling** | Allows bursts of up to N requests in any sub-interval of the window. Once the limit is hit, no requests pass until the oldest timestamp expires | Allows bursts up to the bucket capacity. After that, requests are smoothed to the refill rate. This can feel more "fair" under sustained load |
| **Refill granularity** | N/A — no concept of refill; requests either fit in the window or they don't | Tokens refill continuously (lazy). The longer since the last request, the more tokens accumulate (up to capacity) |
| **Implementation complexity** | **Simple** — a deque of timestamps per user, pruned on each access | **Simple** — one counter and one timestamp per user, with a lazy refill formula |
| **CPU overhead** | O(N) pruning on each request (removing expired timestamps). N is bounded by maxRequests | O(1) per request — just a few arithmetic operations |
| **Edge cases** | A long-idle user has no entries — first request always passes. Uniformly spaced requests work well | A long-idle user returns with a full bucket — can burst immediately. Very bursty traffic followed by silence behaves naturally |

### When to use which

- **Sliding Window Log** is ideal when **exact per-window counting** matters and memory is not a constraint. Good for strict SLAs where you must guarantee "no more than X requests per minute."
- **Token Bucket** is ideal when you want to **smooth out traffic** and allow some degree of bursting while keeping memory constant. It's the more common choice in API gateways (e.g., AWS API Gateway, Stripe).

---

## Distributed Design

The implementations above are single-node (in-memory). To scale across multiple servers, the rate limiter state must be **shared**.

### Option 1: Centralized Redis Store

The most common approach. All API gateway nodes read/write state from the same Redis instance (or cluster).

#### Sliding Window Log with Redis Sorted Sets

- **Data**: `ZADD ratelimit:{userId} {timestamp} {timestamp}` — each element is a request; score = timestamp.
- **Allow request**: Use a Lua script for atomicity:
  1. `ZREMRANGEBYSCORE ratelimit:{userId} 0 {now - windowMs}` — prune expired
  2. `ZCARD ratelimit:{userId}` — count remaining
  3. If count < max, `ZADD` the new timestamp and return `1` (allowed), else return `0`
- **Retry-after**: `ZRANGE ratelimit:{userId} 0 0 WITHSCORES` — get oldest timestamp, compute `(oldest + windowMs) - now`
- **Pros**: Exact semantics, same algorithm as single-node
- **Cons**: O(N) memory per user in Redis; Lua script needed for atomicity

#### Token Bucket with Redis

- **Data**: `HGETALL ratelimit:{userId}` — stores `{tokens, lastRefill}`
- **Allow request**: Lua script:
  1. Read `tokens` and `lastRefill`
  2. Refill: `tokens = min(capacity, tokens + (now - lastRefill) * rate)`
  3. If `tokens >= 1`, decrement and save; return `1`
  4. Else save (updated refill time) and return `0`
- **Retry-after**: Same script variant or a read-only script that computes time until next token
- **Pros**: O(1) memory per user; very efficient
- **Cons**: Slightly more complex Lua script

### Option 2: Consistent Hashing (No Shared State)

Route each user to a specific gateway node via consistent hashing. Each node runs its own in-memory rate limiter for its assigned users.

- **Pros**: No network calls; lowest latency; no single point of failure
- **Cons**: Uneven load if user distribution shifts; node failure causes rehashing (lost state); scaling requires rebalancing

### Option 3: Hybrid / Local + Periodic Sync

Each node runs an in-memory rate limiter, and periodically syncs counters to a central store. The effective limit is `localLimit = globalLimit / numberOfNodes` with some slack.

- **Pros**: Low latency for most requests; tolerates brief inconsistencies
- **Cons**: Can exceed the true limit during sync windows; more complex to reason about

### Recommendation

For most API gateway scenarios, **Redis + Token Bucket (Option 1b)** offers the best balance of accuracy, memory efficiency, and simplicity. The Lua script approach ensures atomic operations without race conditions, and Redis Sorted Sets can be used if exact sliding-window semantics are a hard requirement.
