# Explain the project

Seatline sells seats for fictional events using simulated checkout. The initial implementation was created with AI assistance. Understand the code and make a contribution you can explain independently before using it as an interview project.

## Five-minute walkthrough

1. Show the catalog, choose two seats, reserve, and refresh to restore the hold.
2. Demonstrate a declined payment creating no order; then approve the demo purchase.
3. Open `BookingService.hold`: explain the idempotency advisory lock and ordered seat-row locks.
4. Open `checkout`: show deadline checks after acquiring locks, server-calculated totals, and the unique ticket constraint.
5. Run `node scripts/contention.mjs`. Explain the distinction between 100 total contenders and eight concurrent requests.
6. Explain what happens if Redis is unavailable, a browser disappears, or checkout retries after a lost response.

## Questions to be ready for

- Why does Redis not own the seat inventory?
- Why lock the seat rows in a consistent order?
- Can a UI countdown prevent double booking?
- What does a unique ticket constraint guarantee if application code has a bug?
- Why is a real payment provider harder than the simulated decision?
- How would you implement identity and cross-device ticket recovery?
- How would you measure database contention before choosing a different architecture?

## Honest résumé starting point

- Built a Java/Spring Boot ticketing platform with PostgreSQL seat reservations, expiring holds, idempotent checkout, and Redis-backed rate limiting; developed a TypeScript/React seating and ticket-management interface.
- Validated booking correctness with real-database integration tests and 100 competing requests at concurrency eight, yielding one successful reservation and zero oversold seats.

Adjust wording to reflect your own understanding and contribution. Useful next extensions: authenticated organizer/customer roles; a payment authorization/outbox workflow; SSE availability updates; or a repeatable test across separate API instances.
