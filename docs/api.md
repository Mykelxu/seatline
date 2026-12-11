# HTTP API

POST `/api/session` first to obtain the HttpOnly `seatline_session` cookie. All browser requests are same-origin. UUIDs identify events, reservations, and orders. Example events are seeded by Flyway.

| Method | Path | Purpose |
| --- | --- | --- |
| POST | `/api/session` | Create or refresh the anonymous cookie session |
| GET | `/api/events` | Catalog with database-derived available seat counts |
| GET | `/api/events/{id}/seats` | Seat numbers, available/held/sold state, and session ownership flags |
| POST | `/api/holds` | Reserve 1–6 seats atomically |
| GET | `/api/holds/{id}` | Read an owned hold and expiry |
| DELETE | `/api/holds/{id}` | Release an unconfirmed owned hold |
| POST | `/api/checkout` | Simulated payment decision and transactional purchase |
| GET | `/api/orders` | Visitor's most recent 100 orders and their seats |
| POST | `/api/organizer/events` | Create an event, protected by `X-Organizer-Key` |
| GET | `/actuator/health` | Application, PostgreSQL, and Redis health |

Hold body:

```json
{"eventId":"11111111-1111-1111-1111-111111111111","seats":[1,2]}
```

Checkout body:

```json
{"holdId":"YOUR_HOLD_UUID","approved":true}
```

Send an `Idempotency-Key` header on both operations. Reuse it after an ambiguous network failure. A matching replay returns 200; a new reservation/order returns 201. Different contents with the same session/key return 409. Another buyer winning a seat or an expired hold also returns 409. A simulated decline returns 402. Another visitor's hold returns 404. Rate limits return 429; a Redis admission outage returns 503.

PowerShell example:

```powershell
$visitor = New-Object Microsoft.PowerShell.Commands.WebRequestSession
Invoke-RestMethod http://localhost:8080/api/session -Method Post -WebSession $visitor
$body = @{eventId='11111111-1111-1111-1111-111111111111'; seats=@(1,2)} | ConvertTo-Json
$hold = Invoke-RestMethod http://localhost:8080/api/holds -Method Post -WebSession $visitor -ContentType application/json -Headers @{'Idempotency-Key'='example-hold-1'} -Body $body
$checkout = @{holdId=$hold.id; approved=$true} | ConvertTo-Json
Invoke-RestMethod http://localhost:8080/api/checkout -Method Post -WebSession $visitor -ContentType application/json -Headers @{'Idempotency-Key'='example-checkout-1'} -Body $checkout
```

Organizer bodies contain `title`, `category`, `venue`, future UTC `startAt`, integer `priceCents` (100–50000), integer `seats` (10–120), and `description`. Categories used by the UI are `LIVE MUSIC`, `TECH & IDEAS`, and `JAZZ SESSION`. All events use rows of up to ten seats; there is no custom venue-layout editor.
