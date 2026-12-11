CREATE TABLE events (
 id UUID PRIMARY KEY, title VARCHAR(80) NOT NULL, category VARCHAR(30) NOT NULL,
 venue VARCHAR(100) NOT NULL, start_at TIMESTAMPTZ NOT NULL,
 price_cents INTEGER NOT NULL CHECK(price_cents BETWEEN 100 AND 50000),
 seat_count INTEGER NOT NULL CHECK(seat_count BETWEEN 10 AND 120), description VARCHAR(500) NOT NULL
);
CREATE TABLE holds (
 id UUID PRIMARY KEY, event_id UUID NOT NULL REFERENCES events(id), session_id UUID NOT NULL,
 state VARCHAR(15) NOT NULL CHECK(state IN('HELD','CONFIRMED','RELEASED')),
 expires_at TIMESTAMPTZ NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE TABLE event_seats (
 event_id UUID NOT NULL REFERENCES events(id), seat_no INTEGER NOT NULL,
 hold_id UUID REFERENCES holds(id), held_until TIMESTAMPTZ, order_id UUID,
 PRIMARY KEY(event_id,seat_no)
);
CREATE TABLE orders (
 id UUID PRIMARY KEY, hold_id UUID UNIQUE NOT NULL REFERENCES holds(id),
 event_id UUID NOT NULL REFERENCES events(id), session_id UUID NOT NULL,
 total_cents INTEGER NOT NULL CHECK(total_cents>0), created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
ALTER TABLE event_seats ADD CONSTRAINT seat_order_fk FOREIGN KEY(order_id) REFERENCES orders(id);
CREATE TABLE tickets (
 id UUID PRIMARY KEY, order_id UUID NOT NULL REFERENCES orders(id),
 event_id UUID NOT NULL, seat_no INTEGER NOT NULL,
 UNIQUE(event_id,seat_no), FOREIGN KEY(event_id,seat_no) REFERENCES event_seats(event_id,seat_no)
);
CREATE TABLE requests (
 session_id UUID NOT NULL, request_key VARCHAR(200) NOT NULL,
 operation VARCHAR(20) NOT NULL, fingerprint TEXT NOT NULL, response_id UUID NOT NULL,
 PRIMARY KEY(session_id,request_key)
);
CREATE INDEX orders_session ON orders(session_id,created_at DESC);
CREATE INDEX holds_session ON holds(session_id);
INSERT INTO events VALUES
 ('11111111-1111-1111-1111-111111111111','After Hours','LIVE MUSIC','The Foundry · Atlanta','2027-03-20T23:00:00Z',3500,60,'An intimate evening of electronic music, warm lights, and a room that moves together.'),
 ('22222222-2222-2222-2222-222222222222','Build / Break','TECH & IDEAS','Midtown Studio · Atlanta','2027-03-27T17:00:00Z',2000,80,'A gathering for people who build things. Talks, live demos, and conversations worth staying for.'),
 ('33333333-3333-3333-3333-333333333333','Sunday in Blue','JAZZ SESSION','The Listening Room · Atlanta','2027-04-04T20:00:00Z',2800,50,'An afternoon of jazz, improvisation, and close listening. Every seat is a good one.');
INSERT INTO event_seats(event_id,seat_no) SELECT e.id,s FROM events e CROSS JOIN LATERAL generate_series(1,e.seat_count) s;
