# Backend Engineer Interview

**Stack:** Java • **Time:** 2–3 hours • **Level:** Mid–Senior

---

## 📖 The Scenario

You are designing a **distributed-friendly rate limiter** from scratch for an API gateway. No frameworks. Just **clean thinking, clean code, and smart trade-offs**.

The product team requires each user to be limited to **100 requests per minute**. The system must handle bursty traffic gracefully and be extensible to support different strategies later.

---

## 🧱 What To Build

### Core Interface

Design and implement a `RateLimiter` interface and at least **one concrete implementation** using the **Sliding Window Log** algorithm.

- ✅ Each user must have their own independent limit window
- ✅ The implementation must be **thread-safe**
- ✅ **No external libraries allowed** (no Guava, no Spring, no Redis client)

### API to Implement

Your `RateLimiter` must expose at minimum:

```java
boolean allowRequest(String userId)
```

> Returns `true` if the request is within the rate limit.

```java
long getRetryAfterMs(String userId)
```

> Returns how many milliseconds until the next request slot opens for the user.

---

## ⭐ Bonus (Optional)

- 🔧 Implement a second algorithm, **Token Bucket**, behind the same interface
- 📝 Write a short note comparing the trade-offs between the two algorithms
- 🌐 How would you make this work across **multiple servers**? (No code needed, just your thinking)