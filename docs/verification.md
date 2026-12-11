# Verification evidence

Initial local verification on December 11, 2026:

- 13 Java integration tests against real PostgreSQL 17 and Redis 7. Cases include competing holds, all-or-nothing seat groups, concurrent idempotent reservation and checkout, deadline enforcement, reclaiming expired seats, ownership isolation, declined payment, release, HTTP validation, and the Redis Lua rate limiter.
- Three frontend tests for seat/currency formatting, same-origin cookies/idempotency headers, and server conflict propagation.
- TypeScript type check and production Vite build passed.
- Browser flow: event browsing, selecting two seats, reserving, restoring after refresh, declining a simulated payment, then confirming and seeing two tickets.
- Browser layouts checked at 390, 768, and 1920 pixels, with no page-level horizontal overflow or observed JavaScript exceptions.
- Real HTTP contention run: 100 competing requests, at most eight in flight; one winning hold, 99 seat conflicts; twelve matching checkout attempts; one order and one sold seat. [Raw result](contention.json).

The load result is a small local correctness check, not a production benchmark. Session creation is outside the timed hold phase. The measured latency includes local JVM warmup, connection-pool waits, Redis admission checks, and PostgreSQL transactions. No throughput, user adoption, production deployment, or real payment processing is claimed.

The multi-stage Docker build and packaged HTTP flow run in GitHub Actions to avoid an additional heavy local build. Consult Actions for their actual result; a workflow declaration alone is not evidence of success. Local development servers, test containers, and Docker Desktop are shut down after verification.
