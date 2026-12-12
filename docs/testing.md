# Running the tests

Backend integration tests use a separate PostgreSQL database named `seatline_test` and Redis. They refuse to truncate any database with another name.

Do not run these dependencies alongside the development Compose stack: their host ports overlap.

```sh
docker run --name seatline-check-pg --memory=256m -e POSTGRES_DB=seatline_test -e POSTGRES_USER=seatline -e POSTGRES_PASSWORD=seatline_dev -p 127.0.0.1:55434:5432 -d postgres:17-alpine
docker run --name seatline-check-redis --memory=96m -p 127.0.0.1:56379:6379 -d redis:7-alpine
```

Wait for PostgreSQL to be ready, then:

```sh
cd backend
./mvnw verify
```

On Windows, use `.\mvnw.cmd verify`. Stop the test containers afterward:

```sh
docker stop seatline-check-pg seatline-check-redis
```

For frontend tests and the production build:

```sh
cd frontend
npm ci
npm test
npm run build
```

GitHub Actions runs these checks and a separate end-to-end job that builds the Docker application, waits for its health endpoint, and runs `node scripts/contention.mjs`.
