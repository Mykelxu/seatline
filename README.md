# Seatline

Seatline is an event-booking app where you can discover an event, pick your seats, and reserve them while you check out. Organizers can publish events, and buyers can find their confirmed bookings under My tickets.

The tricky part is keeping reservations correct when people want the same seats. A seating map can look available in two browsers at once, and a checkout request can be sent twice when someone's connection drops. Seatline handles those decisions in the backend: reservations are atomic, holds expire after two minutes, and retrying a purchase returns the same order.

**Java / Spring Boot - PostgreSQL - Redis - React / TypeScript - Docker**

![Seatline event discovery](docs/home.png)

## Booking a seat

Choose an event and select up to six seats. Reserving starts a two-minute countdown, which survives a page refresh. You can release the seats, finish checkout, or let the reservation expire so someone else can book them.

Checkout is simulated: there are no card details or actual charges. The decline option lets you see what happens when payment fails without losing a still-active reservation. Confirmed bookings show the event, seats, and total in My tickets.

![Seat selection and reservation countdown](docs/seats.png)

## How it works

The React frontend talks to a Spring Boot API. PostgreSQL stores events, reservations, orders, and tickets. Redis runs an atomic rate limiter for booking requests.

When someone reserves several seats, the API locks those seat rows in a consistent order and checks their availability in one transaction. Either every requested seat is reserved or none is. Checkout checks that the hold still belongs to the visitor and has not expired, calculates the total from the stored price, and writes the order and tickets together. A unique constraint prevents two tickets from being issued for the same seat.

Both reservation and checkout requests accept idempotency keys. If a client loses the response and sends the same request again, it gets the original reservation or order. Expiry is decided using database time, so the browser's countdown is never the authority on whether a purchase can complete.

```mermaid
flowchart LR
    Browser[React / TypeScript] --> API[Spring Boot API]
    API -->|rate limit| Redis[(Redis)]
    API -->|transactions + seat locks| DB[(PostgreSQL)]
    DB --> Holds[Reservations]
    DB --> Orders[Orders + tickets]
```

## Quick browser demo

To try the interface without Java, PostgreSQL, Redis, or Docker:

```sh
cd frontend
npm ci
npm run dev:demo
```

Open **http://localhost:5173**. The preview supports browsing, seat selection, reservation expiry, simulated checkout, and saved tickets using local browser storage. A visible banner identifies demo mode, and **Reset demo** clears its sample bookings. The organizer key in this mode is `demo`.

This mode does not connect to the Java API or demonstrate its shared-inventory/concurrency guarantees. The regular Docker build still uses the real backend.

For a free static deployment, import the repository into Vercel, set the root directory to `frontend`, and use the included `vercel.json`. It builds with `npm run build:demo` and publishes `dist`; no backend has to wake up before the interface opens. The same build output can be served by Cloudflare Pages. Neither option runs the Java server.

## Running it

Start Docker Desktop, then run:

```sh
docker compose up --build -d
```

Open **http://localhost:8080**. The Docker build bundles the React frontend into the Java app, so everything is served from the same address.

To stop it:

```sh
docker compose down
```

Booking data stays in the PostgreSQL volume. Services do not restart automatically. Runtime memory limits are set to 384 MiB for the app, 256 MiB for PostgreSQL, and 96 MiB for Redis; image builds and Docker Desktop use additional memory.

For event creation, choose **Host an event** and enter the local organizer key `local-demo-organizer`. Set `ORGANIZER_KEY` to change it. The included credentials and HTTP cookie settings are intended for local development; hosted setup needs its own secrets and HTTPS configuration.

## Checking the booking guarantees

The backend has 13 integration tests against real PostgreSQL and Redis. They cover competing buyers, multi-seat transactions, duplicate requests, expiration, session ownership, payment declines, and rate limits. The frontend has three tests, and GitHub Actions checks both builds plus the complete Docker application.

The HTTP contention test sends 100 competing requests for one seat, with up to eight requests in flight. The recorded run produced one reservation and 99 conflicts. Twelve matching checkout requests then produced one order and one sold seat.

```sh
node scripts/contention.mjs
```

Run it while the app is available. It creates a labeled test event and leaves it in the database. [Recorded results](docs/contention.json) include the test conditions and timings.

[API reference](docs/api.md) - [Transaction design](docs/design.md) - [Test setup](docs/testing.md) - [Verification notes](docs/verification.md)

## Development

With Java 17+ and Node 22+ installed:

```sh
docker compose up -d db redis
cd backend
./mvnw spring-boot:run
```

On Windows, use `.\mvnw.cmd spring-boot:run`. In another terminal:

```sh
cd frontend
npm ci
npm run dev
```

Open http://localhost:5173. Vite forwards API requests to the Java server. Stop both processes and run `docker compose down` when finished.

The app currently uses anonymous browser sessions and simulated payments. It does not implement user accounts, refunds, real ticket scanning, or a waiting room. PostgreSQL remains the source of truth for seat ownership; Redis rate limiting is not an inventory lock or an anti-bot system.
