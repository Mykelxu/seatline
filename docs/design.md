# Reservation correctness

## PostgreSQL owns inventory

Redis is deliberately not used as the source of truth for seat ownership. A cache eviction, rate-limit restart, or Redis outage cannot sell a seat twice. PostgreSQL rows and constraints decide whether a reservation or order can commit.

`event_seats` has a primary key on event and seat number. `tickets` independently has a unique constraint on that same pair. The latter is a final invariant: there cannot be two ticket rows for one seat at an event.

## Hold transaction

1. Validate one to six distinct seat numbers and the idempotency key.
2. Take a transaction-scoped advisory lock on a hash of session/key. This serializes only matching retry identities; a hash collision merely adds serialization.
3. Return the original hold on a matching replay, or reject mismatched contents.
4. Lock all requested seat rows with `SELECT ... ORDER BY seat_no FOR UPDATE`.
5. Reject the entire request if any seat is sold or actively held.
6. Insert one hold with a database-clock expiry and update all selected seats.
7. Store the idempotency response ID and commit together.

The ordered lock acquisition avoids reversed multi-seat lock ordering. A five-second lock timeout bounds database lock waits. A timeout or database error rolls back rather than committing a partial reservation. Not every operational database failure currently maps to a friendly HTTP error.

[PostgreSQL's row-locking semantics](https://www.postgresql.org/docs/17/explicit-locking.html#LOCKING-ROWS) provide the mutual exclusion; the client seat map is only a periodically refreshed view.

## Checkout transaction

Checkout serializes the session/key, locks the visitor-owned hold, and then locks its current seat rows in numeric order. A previously confirmed hold returns its existing order, even if the caller changed the retry key. An expired or released hold cannot be purchased.

Expiry is checked **after** row locks are acquired. The service calculates the total from the stored event price, inserts the order and unique tickets, marks seats sold, and performs another deadline-guarded hold update. If the deadline passed during checkout, throwing the conflict rolls back the order and every ticket.

The simulated decline returns 402 before any order is written. The visitor retains the live hold and may try again. There is no external payment side effect, so no claim of handling real payment reconciliation is made.

## Expiry and recovery

There is no background sweeper. Availability queries treat an elapsed `held_until` as available. A new reservation locks and overwrites expired ownership. Old holders cannot check out after expiry or reclaim ownership with a stale request. Idempotent replay of an expired hold returns that original expired hold; a genuinely new attempt needs a new key.

The UI uses the hold's server timestamp to initialize its countdown. Browser timers are advisory; database time remains authoritative even if the browser sleeps or its clock changes. Pending holds can be restored after refresh using the last hold ID in local storage and the HttpOnly session cookie.

## Redis and failure behavior

A Lua script increments a per-session/per-operation counter and sets the first increment's 60-second expiry atomically. Mutations reject attempts above 30 in that window with 429. Redis errors reject new mutations with 503. Rate limiting does not grant access to inventory and is not a virtual waiting room.

The fixed-window limiter can admit a burst at window boundaries; new anonymous sessions can bypass per-session limits. Production traffic needs authenticated quotas, trusted proxy/IP handling, and bot/abuse controls.

## Limits

- READ COMMITTED plus row locks is used; transactions are small, but hot seats can still create lock contention.
- There is one event-price value and no dynamic pricing, seat-tier pricing, fees, or refunds.
- Holds and idempotency records persist without scheduled retention cleanup.
- Anonymous browser sessions are possession-based identities, not verified user accounts.
- There is no real payment provider. A production provider requires idempotent payment operations, webhook verification, and compensating/refund paths when inventory and payment diverge.
- The seat map polls; it does not use WebSockets or SSE. Adding either would improve propagation latency without changing the booking invariant.
- Runtime Docker memory limits are for modest local use, not production sizing guarantees.
