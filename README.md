# Seatline

An event-ticketing platform built with **Java 17 / Spring Boot 4.2, PostgreSQL 17, Redis 7, TypeScript, React, and Docker**.

Discover an event, select seats, hold them for two minutes, and complete a simulated checkout. Organizers can publish events. The backend focuses on the hard part: keeping reservations and orders correct when requests race, retry, or arrive after a hold expires.

![Seatline event discovery](docs/home.png)
![Interactive seat selection and checkout](docs/seats.png)

This is a portfolio project with fictional events and simulated payments. Initial implementation was created with AI assistance. It is not deployed as a production ticketing business.

## Run on demand

Start Docker Desktop, then from this directory:

```sh
docker compose up --build -d
```

Open **http://localhost:8080**. The Java container serves the React frontend and API on the same origin. PostgreSQL stores events, holds, orders, tickets, and idempotency records. Redis handles booking admission rate limits.

**Stop when finished:**

```sh
docker compose down
```

Database data persists in the `seatline-data` volume. No restart policy automatically starts services. Runtime memory limits are configured: app 384 MiB, PostgreSQL 256 MiB, Redis 96 MiB. Docker Desktop itself uses additional memory, and image builds have separate resource needs. Quit Docker Desktop after stopping the project if you want that memory back.

## Try it

1. Choose **After Hours**, then select one or more seats.
2. Reserve them. Refresh the browser: the reservation and its remaining time return.
3. Enable **Test a declined payment** to exercise the failure path. No order is created; the seats remain held until expiry.
4. Disable the checkbox and confirm. **My tickets** shows the order and seat numbers.
5. In another browser profile, try reserving the same seats. The server rejects conflicting reservations.
6. Let a hold expire. Another visitor can reclaim those seats without waiting for a cleanup job.

No card details or actual money are involved. A ticket record is a demo booking confirmation, not a valid admission credential.

**Organizer:** click **Host an event** and use the local development key `local-demo-organizer`. Set the `ORGANIZER_KEY` environment variable before starting Compose to change it. This shared development key is not a production identity/role system. Never expose the default configuration to the internet.

## Why this backend is interesting

- **Atomic multi-seat holds:** lock selected seat rows in a consistent order; if any seat is unavailable, reserve none.
- **Expiration without a sweeper:** database time determines whether a hold is live. Expired seats can be reclaimed directly.
- **Idempotent submission and checkout:** a session-scoped key and transactional request record return the original result when a client retries. Different request contents with the same key return 409.
- **No duplicate sold seat:** both seat locking and a unique `(event_id, seat_no)` ticket constraint enforce correctness.
- **Safe deadline checks:** checkout checks expiry after acquiring seat locks and again before confirming the hold. Failure rolls back the entire order transaction.
- **Redis admission rate limiting:** an atomic Lua counter allows 30 attempts per session/operation per minute. Redis failure makes new booking mutations fail closed; it never becomes the inventory authority.
- **Session ownership:** opaque HttpOnly, SameSite=Strict cookies scope holds and orders to an anonymous visitor. Another session cannot inspect or purchase their hold.
- **Live availability:** the seat map polls every three seconds. Stale displays cannot bypass the server's reservation transaction.

There is no virtual waiting-room queue, real payment integration, account login, or fraud prevention in this version. Rate limiting is not a substitute for those systems.

## Architecture

```mermaid
flowchart LR
    Browser[React / TypeScript] -->|same-origin JSON + HttpOnly cookie| API[Spring Boot API]
    API -->|atomic Lua rate check| Redis[(Redis)]
    API -->|transaction + ordered seat locks| DB[(PostgreSQL)]
    DB --> Holds[Expiring holds]
    DB --> Orders[Orders + unique tickets]
    DB --> Keys[Idempotency records]
```

See [transaction design](docs/design.md), [API reference](docs/api.md), [verification evidence](docs/verification.md), and [interview walkthrough](docs/interview.md).

## Tests and reproducible contention check

Java integration tests run against **real PostgreSQL and Redis**, not an in-memory SQL substitute. Create isolated dependencies:

```sh
docker run --name seatline-check-pg --memory=256m -e POSTGRES_DB=seatline_test -e POSTGRES_USER=seatline -e POSTGRES_PASSWORD=seatline_dev -p 127.0.0.1:55434:5432 -d postgres:17-alpine
docker run --name seatline-check-redis --memory=96m -p 127.0.0.1:56379:6379 -d redis:7-alpine
cd backend
./mvnw verify
```

Windows: use `.\mvnw.cmd verify`. Wait for PostgreSQL to be ready. Tests refuse to truncate a database whose name is not `seatline_test`. Stop these containers after testing. Their host ports overlap with the development Compose dependencies, so run one setup at a time.

```sh
cd frontend
npm ci
npm test
npm run build
```

With the complete app running, from the repository root:

```sh
node scripts/contention.mjs
```

The script creates a labeled fixture event, sends **100 competing reservation requests with at most eight in flight**, and checks that only one buyer reserves the contested seat. It then retries checkout twelve times and verifies one order and one sold seat. It leaves the fixture event in the local database; it never deletes existing events. See the [recorded result](docs/contention.json). This is a correctness test under contention, not a production capacity benchmark.

GitHub Actions runs the Java integration suite, frontend tests/build, and the packaged Docker application with the HTTP contention script.

## Develop from source

Java 17+, Node 22+, Docker, and the included Maven wrapper:

```sh
docker compose up -d db redis
cd backend
./mvnw spring-boot:run
```

Second terminal:

```sh
cd frontend
npm ci
npm run dev
```

Open http://localhost:5173. Vite proxies `/api` to the Java backend. Shut down both processes and `docker compose down` after use.

## Scope and next steps

The frontend restores the most recently reserved hold in that browser; other abandoned holds expire naturally. Cookie sessions last 24 hours. There is no account-based ticket recovery across devices. The development cookie is not `Secure` because local HTTP is supported; HTTPS deployments need secure cookies, proper identity, CSRF/threat review, and organizer authorization. Visitors can create new anonymous sessions, so the session-based rate limit is not an anti-bot defense.

Prices and totals are calculated server-side. There is no external payment provider, payment webhook, email delivery, cancellation/refund workflow, ticket-scanning endpoint, or inventory editing after event creation. Orders are limited to the most recent 100 per visitor. Expired hold and request records need a retention policy for long-running deployments.

A useful next extension is payment authorization plus a transactional outbox for ticket delivery. This requires careful reconciliation of payment success with inventory expiry; it should not be added as a cosmetic payment form.
