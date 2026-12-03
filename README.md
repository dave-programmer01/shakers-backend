# Shakers backend

The API behind a student game room's pool and ping pong tables: a live line ("got next"), calling parties up to
tables, match results, Elo ratings and a leaderboard. Students sign in with their CUNY email.

Java 25 · Spring Boot 4 (Web MVC, Security, Data JPA, WebSocket/STOMP) · PostgreSQL 16 · Flyway · Testcontainers

## Run it locally

You need Docker and JDK 25.

1. Create a `.env` file in this folder. It's git-ignored; never commit it.

   ```
   POSTGRES_USER=shakers
   POSTGRES_PASSWORD=<choose one>
   JWT_SECRET=<output of: openssl rand -base64 32>
   ```

2. Start the app:

   ```
   ./mvnw spring-boot:run
   ```

   Spring Boot starts Postgres from `compose.yaml`, Flyway creates the schema, and the API listens on
   `http://localhost:8080`.

In development, login codes and push notifications are written to the log instead of being sent.

To make yourself an admin, run `UPDATE users SET role = 'ADMIN' WHERE email = '...';` in psql, then sign in
again. The role is copied into the token when it's issued.

## Tests

```
./mvnw test
```

Needs Docker. Each test class starts its own Postgres with Testcontainers. The one exception is
`ShakersApplicationTests`, the generated smoke test, which connects to the local database: run
`docker compose up -d` first.

The concurrency protections (the game lock, the unique indexes, `@Version`, after-commit events) each have a test
that fails when that protection is removed.

## How it works

**The line.** Each game has its own line. A party is one player, two players, or a player with a guest. Position
is simply `joined_at` order. When a table has room, the oldest waiting party is pulled onto it. Table status is
worked out from the parties on it: `OPEN`, `WAITING_FOR_OPPONENT`, `IN_PLAY`, or `NEEDS_PARTNER` (a pair against a
solo player, who can add a partner).

**Locking.** Every change to a game's line takes a row lock on that game (`SELECT ... FOR UPDATE`), so changes to
one game happen one at a time. That's what guarantees at most two parties per table and no duplicate party from a
double-tap. "One active party per user, across all games" is a partial unique index in the database.

**No-shows.** A party that's called up has 2 minutes to tap "I'm here". After that, the other party at the table
can skip them. A party that has checked in can never be skipped. Every line closes at 3 AM New York time.

**Matches.** Winner stays on. A result reported by the winner waits for the losing side to confirm or reject it.
A result reported by the loser (which is also how you forfeit) and any match with a guest are confirmed straight
away. Results nobody answers are confirmed automatically after 24 hours.

**Ratings.** Elo with K = 32; doubles uses each team's average rating. The leaderboard shows players who played
in the last 30 days, and equal ratings share a rank (1, 2, 2, 4).

**Live updates.** STOMP over WebSocket at `/ws`. Send `Authorization: Bearer <token>` as a header on the CONNECT
frame, then subscribe to `/topic/games/{gameId}/line`. Every change sends the full line view, the same as
`GET /games/{id}/line`, including a `lineVersion`: ignore any view with a lower version than one you already have.
Views are only sent after the change has committed. Heartbeats are every 10 seconds.

**Push notifications.** Through Expo: "You're up" when your party is called to a table, "Confirm your result" when
someone reports a win against you, and "You were skipped".

## API

Every endpoint except `/auth/**` and `/actuator/health` needs `Authorization: Bearer <token>`.
Errors are [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) ProblemDetail JSON.

| Method | Path | Body | |
|---|---|---|---|
| POST | `/auth/request-code` | `{email}` | Emails a 6-digit code |
| POST | `/auth/verify` | `{email, code}` | Returns `{token, user, needsUsername}` |
| GET | `/me` | | |
| PATCH | `/me/username` | `{username}` | 3–20 letters, digits or `_` |
| GET | `/me/matches/pending` | | Results waiting for you to confirm |
| POST | `/me/push-tokens` | `{token}` | Expo push token |
| DELETE | `/me/push-tokens/{token}` | | URL-encode the token |
| GET | `/users/{id}` | | Profile: ratings and recent matches |
| GET | `/games` | | |
| GET | `/games/{id}/tables` | | |
| GET | `/games/{id}/leaderboard?format=` | | `SINGLES` or `DOUBLES` |
| GET | `/games/{id}/line` | | The line view |
| POST | `/games/{id}/line` | `{partner?: {userId} or {guestName}}` | Join |
| DELETE | `/games/{id}/line/me` | | Leave (not while your game is in play) |
| POST | `/tables/{id}/check-in` | | "I'm here" |
| POST | `/tables/{id}/skip` | `{partyId}` | Skip a party that didn't show |
| GET | `/tables/{id}/partner-suggestion` | | Oldest solo player waiting |
| POST | `/tables/{id}/partner` | `{userId}` or `{guestName}` | Fill the short side |
| POST | `/tables/{id}/result` | `{winningPartyId, losingPartyId}` | Report a result |
| POST | `/matches/{id}/confirm` | | Losing side only |
| POST | `/matches/{id}/reject` | | Losing side only |
| POST | `/admin/games/{id}/tables` | `{name}` | Admin |
| PATCH | `/admin/tables/{id}` | `{active}` | Admin |

## Configuration

Set in `src/main/resources/application.properties`:

| Property | Default | |
|---|---|---|
| `app.auth.allowed-email-domain` | `login.cuny.edu` | Only these addresses can sign in |
| `app.auth.jwt-secret` | `${JWT_SECRET}` | Base64, at least 32 bytes |
| `app.auth.jwt-ttl` | `30d` | |
| `app.auth.code-ttl` / `max-attempts` | `10m` / `5` | Login codes |
| `app.line.reset-cron` | `0 0 3 * * *` | New York time |
| `app.matches.auto-confirm-cron` | every 10 minutes | |
| `app.websocket.heartbeat` | `10s` | |
| `app.push.sender` | `logging` | Set to `expo` in production |
| `app.scheduling.enabled` | `true` | Tests turn it off |

## Before you deploy

- **Run a single instance.** The WebSocket broker keeps subscriptions in memory, so a second instance would need a
  broker between them (RabbitMQ or Redis) first.
- Set `app.push.sender=expo`.
- Give `JWT_SECRET` a fresh random value; tokens signed with the old one stop working.
