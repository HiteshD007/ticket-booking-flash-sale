# Run, Demo & Benchmark

How to run the project, prove that it works, and show it to someone. Every demo says **what** it shows, **how** to run it, what you **should see**, and what to **say** in an interview.

- Commands are for **PowerShell**, in the `backend/` folder unless stated otherwise.
- Docker Desktop must be running.
- Expected results come from a real run on 2026-12-23 on one laptop. Your times will differ a little; counts and status codes should be the same.

| # | Demo | Proves | Time |
| --- | --- | --- | --- |
| 1 | [Two browsers](#demo-1-live-seat-updates-in-two-browsers) | real-time updates | 1 min |
| 2 | [50 users, 1 seat](#demo-2-50-users-race-for-one-seat) | no double booking | 10 s |
| 3 | [Same request twice](#demo-3-the-same-checkout-sent-twice) | idempotency | 10 s |
| 4 | [2,000 live viewers](#demo-4-2000-live-viewers) | WebSocket fan-out | 20 s |
| 5 | [Two backend instances](#demo-5-changes-travel-between-instances) | horizontal scaling | 20 s |
| 6 | [nginx cache](#demo-6-nginx-as-a-cdn) | caching, surviving a backend outage | 1 min |
| 7 | [Kill an instance](#demo-7-kill-one-backend-instance) | failover | 1 min |
| 8 | [Stop Redis](#demo-8-stop-redis) | graceful degradation | 1 min |
| 9 | [Try to break in](#demo-9-try-to-break-in) | tokens, roles, private network | 1 min |
| 10 | [Payments that go wrong](#demo-10-payments-that-go-wrong) | queue, outbox, saga, refunds | 2 min |
| 11 | [A crowd](#demo-11-a-crowd-a-waiting-room-and-a-bot) | rate limits, waiting room | 1 min |
| 12 | [Slow dependencies](#demo-12-slow-dependencies) | circuit breaker, bulkhead, retry | 2 min |
| 13 | [Read replica](#demo-13-the-read-replica) | replication lag, failover of reads | 1 min |
| 14 | [Restore drill](#demo-14-restore-deleted-bookings) | backups, point-in-time recovery | 20 s |
| 15 | [Partitioning](#demo-15-partitioning) | when partitions help and when they hurt | 1 min |
| 16 | [Pool sizes](#demo-16-how-many-database-connections) | connection pool tuning | 10 min |
| 17 | [Deploy under load](#demo-17-deploy-under-load) | CI/CD, canary, rollback, secrets | 8 min |

**Short on time?** Show 1, 2 and 7 (about 3 minutes); add 9 if security comes up.

---

## 1. Run the app

### For demos: everything in Docker

**What:** nginx → API gateway → auth-service, payment-service, notification-service and **two** main-service instances, plus the frontend, Postgres with a read replica, Redis, RabbitMQ and a fake payment gateway.

1. Stop the IntelliJ apps.
2. Start everything. The first build takes a few minutes:

   ```powershell
   docker compose --profile app up -d --build --scale main-service=2
   ```

3. Check that it's ready:

   ```powershell
   docker compose --profile app ps
   ```

   **Should show:** 13 containers, with both `main-service` ones `healthy`.

4. Open the demo match: http://localhost:8090/match/00000000-0000-0000-0000-00000000b001

**Logging in:** any phone number works, and in this setup the code is always **`000000`** (dev only). Seed users: `9000000002` (user), `9000000001` (admin).

**Stop:** `docker compose --profile app down`. Your data is kept. **Don't add `-v`: it deletes the database.**

**Start without rebuilding** (e.g. after Demo 17): leave out `--build`.

### For development

1. In IntelliJ, start `TicketingApplication` (it also starts Postgres and its replica, Redis, RabbitMQ and the fake gateway), then `AuthApplication`, `PaymentApplication`, `NotificationApplication` and `GatewayApplication`.
2. In `frontend/`: `npm install` (first time only), then `npm run dev`.
3. Open http://localhost:3000. The login code is in the `AuthApplication` log. (For a fixed code, set `AUTH_OTP_FIXED_CODE=000000`.)

---

## 2. Demos

All of them need the Docker setup above.

### Demo 1: live seat updates in two browsers

**What:** a seat held in one browser changes colour in the other at once.

**Steps:**

0. Log in first in window A (top right).
1. Open the demo match in two windows, side by side, and open the **same block** in both.
2. Wait 5 seconds (the page polls until its live connection has settled).
3. In window A, pick a seat and press **Checkout**.
4. Watch window B.
5. In window A, press **Release seats**.

**Should see:** in B the seat turns orange in under half a second, and green again after the release.

**Extra:** in B, press F12 → Network → Socket (or WS) → `seat-updates` → Messages. You'll see small messages like `{"seats":{"HELD":[42]}}`.

**Say:** "The server pushes only what changed over a WebSocket. Every 30 seconds the page also reloads the full status, because Redis Pub/Sub can lose a message. Push for speed, pull for correctness."

### Demo 2: 50 users race for one seat

**What:** 50 different users try to book the same seat at the same moment, spread over both instances.

```powershell
& "C:\Program Files\Git\bin\bash.exe" scripts/race-demo.sh 50 500
```

`50` = users, `500` = seat. You can run it again and again: the winner releases the seat at the end.

**Should see:**

```text
status  count
201     1
409     49
...
winner released the seat: 204
```

**One** winner (201 Created) and 49 rejected (409, `SEATS_UNAVAILABLE`). Two winners would be a double booking.

**Say:** "The hold is a Lua script in Redis, which runs atomically, so only one user can win. Postgres checks again when the booking is confirmed, so even if Redis lost a hold, a seat can't be sold twice."

### Demo 3: the same checkout sent twice

**What:** a user double-clicks, or retries after a timeout. They must not get two bookings.

```powershell
$api = "http://localhost:8090/api/v1"
Invoke-RestMethod "$api/auth/otp" -Method Post -ContentType "application/json" -Body '{"phone":"+919000000002"}' | Out-Null
$login = Invoke-RestMethod "$api/auth/login" -Method Post -ContentType "application/json" -Body '{"phone":"+919000000002","code":"000000"}'
$headers = @{ Authorization = "Bearer $($login.accessToken)"; "Idempotency-Key" = [guid]::NewGuid().ToString() }
$body = '{"matchId":"00000000-0000-0000-0000-00000000b001","seatIndexes":[700]}'
1..2 | ForEach-Object {
  $r = Invoke-WebRequest "$api/bookings" -Method Post -Headers $headers -ContentType "application/json" -Body $body -UseBasicParsing
  "$($r.StatusCode)  booking $(($r.Content | ConvertFrom-Json).id)"
}
```

**Should see:** first 201, then 200, with the **same booking id**:

```text
201  booking 2bbdfb39-a4b8-47ef-a0c4-4bf96d06ec43
200  booking 2bbdfb39-a4b8-47ef-a0c4-4bf96d06ec43
```

**Clean up** (frees the seat; otherwise the hold expires after 10 minutes):

```powershell
$id = ($r.Content | ConvertFrom-Json).id
Invoke-RestMethod "$api/bookings/$id/release" -Method Post -Headers $headers
```

**Say:** "The browser sends a unique key with each checkout. A unique constraint in Postgres makes the second request return the first booking instead of creating another."

### Demo 4: 2,000 live viewers

**What:** 2,000 connections watch one match. A seat is held and released 10 times, and we measure how fast **every** viewer hears about each hold.

```powershell
docker run --rm --network ticketing_edge -v "${PWD}/scripts:/scripts" node:24-alpine node /scripts/ws-demo.mjs 2000 http://cdn:80
```

**Should see:**

```text
2000 connected over 1 server(s) in 3301 ms
checkout click → seen by a viewer: p50 133 ms, p99 242 ms, max 245 ms; missed 0 of 20000; dropped connections 0
```

| Output | Meaning | Good result |
| --- | --- | --- |
| p50 | half the updates arrived within this time | about 130–240 ms |
| p99 | 99% arrived within this time | about 250–500 ms |
| missed | updates that never reached a viewer | 0 |
| dropped connections | viewers that were disconnected | 0 |

**While it runs:** `docker stats` in another terminal shows CPU and memory.

**Why in a container:** from Windows, Docker Desktop's port forwarding stops just short of 2,000 connections. That's a limit of the test setup, not of the backend.

**Say:** "Up to 200 ms of the delay is on purpose. The server collects changes and sends one message per match every 200 ms. With 500 changes a second and 10,000 viewers, that's 50,000 messages a second instead of 5 million. A slow browser is disconnected, so it can't slow down the others."

### Demo 5: changes travel between instances

**What:** half the viewers are on instance 1, half on instance 2. All bookings go **only** through instance 1.

```powershell
docker run --rm --network ticketing_backend -e AUTH=http://auth-service:8081 -v "${PWD}/scripts:/scripts" node:24-alpine node /scripts/ws-demo.mjs 2000 http://ticketing-main-service-1:8080 http://ticketing-main-service-2:8080
```

It joins the private `backend` network, because the services can't be reached from anywhere else.

**Should see:** still 0 missed:

```text
2000 connected over 2 server(s) in 1431 ms
checkout click → seen by a viewer: p50 197 ms, p99 355 ms, max 357 ms; missed 0 of 20000; dropped connections 0
```

If instances didn't share changes, half (10,000) would be missed.

**Say:** "Each change is published to a Redis channel that every instance listens to, and each instance forwards it to its own viewers. So no sticky sessions are needed, and I can add instances freely."

### Demo 6: nginx as a CDN

**What:** nginx answers public requests from its own copy, even when the backend is down.

1. Run this **twice**:

   ```powershell
   curl.exe -s -o NUL -D - "http://localhost:8090/api/v1/stadiums/00000000-0000-0000-0000-00000000a001/layout?v=1"
   ```

   **Should see:** `Cache-Control: max-age=31536000, public, immutable`, and `X-Cache-Status: MISS`, then `HIT`. (If the page already loaded the layout, it's HIT the first time too.)

2. Stop both backends and run the `curl.exe` command again:

   ```powershell
   docker compose --profile app stop main-service
   ```

   **Should see:** still `200` and `HIT`.

3. Start them again:

   ```powershell
   docker compose --profile app start main-service
   ```

| `X-Cache-Status` | Meaning |
| --- | --- |
| MISS | no copy; nginx asked the backend |
| HIT | answered from nginx's copy |
| REVALIDATED | the copy was old; the backend confirmed it hasn't changed (304) |
| STALE | the backend is down, so nginx served an old copy |
| no header | never cached, e.g. bookings |

**Where the code is.** The backend decides how long to cache; nginx follows its `Cache-Control` header.

| What | Where |
| --- | --- |
| Cache, routes, WebSocket | `infra/nginx/nginx.conf` |
| Layout: 1 year | `LayoutController.java` |
| Seat status: 1 second | `SeatStatusController.java` |
| Match list and details | `MatchController.java` |
| ETag / 304 | `EtagConfig.java` |

**Say:** "Data is split by how fast it changes. The layout is big but never changes, so it's cached for a year with its version in the URL. Seat status changes constantly, so it's tiny (2 bits per seat) and cached for only 1 second. That second still matters: thousands of viewers become about one request a second to the backend."

### Demo 7: kill one backend instance

**What:** one instance crashes and users barely notice.

1. Keep the demo match open in a browser.
2. Kill an instance:

   ```powershell
   docker kill ticketing-main-service-2
   ```

3. Send 10 requests (uses `$login` from Demo 3):

   ```powershell
   1..10 | ForEach-Object { curl.exe -s -o NUL -w "%{http_code} %{time_total}s\n" -H "Authorization: Bearer $($login.accessToken)" http://localhost:8090/api/v1/me/bookings }
   ```

   **Should see:** all `200`. At most one or two take about 1 second, the rest well under 0.1 s. (Reads the dead instance was working on are repeated on the other one. Writes aren't: they get a 503.)

4. The page keeps working. If it was connected to the killed instance, it reconnects within seconds.
5. Bring it back: `docker start ticketing-main-service-2`

**Say:** "The instances keep no important data themselves: holds are in Redis and bookings in Postgres. The API gateway gives up on a dead instance after 1 second and tries the other. This demo once found a real problem: with a default 60-second timeout, one request took 38 seconds."

### Demo 8: stop Redis

**What:** without Redis nobody can check out, but everything else keeps working.

1. Log in, open the demo match and select a seat.
2. Stop Redis:

   ```powershell
   docker compose stop redis
   ```

3. Press **Checkout**.
   **Should see:** "Checkout is briefly unavailable. Try again in a moment." It answers at once (503, about 40 ms) instead of hanging.
4. Open http://localhost:8090 and the match again. **Should see:** both still load.
5. Start Redis and wait about 5 seconds. Checkout works again:

   ```powershell
   docker compose start redis
   ```

**Say:** "I chose to refuse checkouts rather than risk selling a seat twice: consistency over availability for bookings, availability over freshness for browsing."

### Demo 9: try to break in

**What:** requests without a valid token, or without the right role, get nowhere. Uses `$login` from Demo 3 (a normal user).

```powershell
$bad = "http://localhost:8090/api/v1"
curl.exe -s -o NUL -w "no token:         %{http_code}\n" $bad/me/bookings
curl.exe -s -o NUL -w "claimed identity: %{http_code}\n" -H "X-User-Id: 00000000-0000-0000-0000-00000000c002" $bad/me/bookings
curl.exe -s -o NUL -w "changed token:    %{http_code}\n" -H "Authorization: Bearer $($login.accessToken)x" $bad/me/bookings
curl.exe -s -o NUL -w "user as admin:    %{http_code}\n" -X POST -H "Authorization: Bearer $($login.accessToken)" $bad/admin/stadiums
curl.exe -s -o NUL -w "skip the gateway: %{http_code}\n" http://localhost:8080/actuator/health
```

**Should see:** `401`, `401`, `401`, `403`, and `000` (no connection: main-service has no public port).

**Say:** "The gateway checks the token's signature with a public key, and main-service checks it again, because a header or a network position proves nothing. Only the gateway is on both networks, so nobody can go around it."

### Demo 10: payments that go wrong

**What:** six users pay at the same time, each with a different problem.

```powershell
node scripts/pay-demo.mjs
```

**Should see** (the last line takes about a minute):

```text
✔ decline  declined, second try CONFIRMED after 0.5 s
✔ release  seats given up, then paid: refunded after 2.0 s
✔ pay      CONFIRMED after 0.3 s
✔ twice    CONFIRMED after 0.3 s
✔ late     CONFIRMED after 20.5 s
✔ lost     CONFIRMED after 61.5 s
```

**In the browser:** book a seat and press **Pay**. The fake gateway's page has a button for each case.

**Proof that a double webhook counts once:** press "Pay, webhook sent twice". `docker compose --profile app logs fake-gateway` shows two webhooks, `logs payment-service` one "captured" and one "repeated webhook ignored", and `logs notification-service` one ticket.

**The ticket message:** `docker compose --profile app logs notification-service`.

**Stop the queue while people pay:** run `docker compose stop rabbitmq`, then `node scripts/pay-demo.mjs pay` and, in a second terminal, `docker compose start rabbitmq`. The booking is confirmed a few seconds after RabbitMQ is back.

**Say:** "Payment and booking are in different databases, so there's no shared transaction. Each service saves its change and an event together (outbox), and the next one reacts. If the booking can't take the money, an event triggers the refund. When a webhook is lost, a job asks the gateway."

---

### Demo 11: a crowd, a waiting room and a bot

**What:** 200 people want the same 300 seats, first without and then with a waiting room of 20 places. Then a bot floods checkout.

```powershell
node scripts/crowd-demo.mjs
```

**Should see** (about a minute; the numbers vary a little):

```text
              shopping at once   got seats   "just taken"   seconds in all
without       200                200         72–97          7–9
with room     20                 200         11             35–37
✔ checkout without waiting: 409 NOT_ADMITTED
✔ a bot sends 100 checkouts at once: 5 × 422, 95 × 429
✔ someone else at the same moment: 201
```

**In the browser:** switch the room on for the seeded match, with one place. In PowerShell:

```powershell
$api = "http://localhost:8090/api/v1"; $match = "00000000-0000-0000-0000-00000000b001"; $json = "application/json"
Invoke-RestMethod "$api/auth/otp" -Method Post -ContentType $json -Body '{"phone":"+919000000001"}'
$admin = @{ Authorization = "Bearer " + (Invoke-RestMethod "$api/auth/login" -Method Post -ContentType $json -Body '{"phone":"+919000000001","code":"000000"}').accessToken }
Invoke-RestMethod "$api/admin/matches/$match/waiting-room" -Method Put -Headers $admin -ContentType $json -Body '{"opensAt":"2026-01-01T00:00:00Z","maxActive":1}'
```

Open the match in a normal and a private window, log in with two different numbers, and join in both. One gets the seat map, the other waits. Check out in the first: the second one gets in within a few seconds.

**Switch it off again:** `Invoke-RestMethod "$api/admin/matches/$match/waiting-room" -Method Delete -Headers $admin`

**Say:** "The queue is a sorted set in Redis. A script fills free places every second, atomically, so the cap holds with many instances. It costs time: the sale takes longer, but far fewer people lose their seats at checkout. The gateway limits each user with a token bucket, so one bot can't use up capacity."

---

### Demo 12: slow dependencies

**What:** 60 users pay while the payment company is slow, then failing; then they check out while Redis hangs. "My bookings" runs alongside, to show whether the trouble spreads.

```powershell
node scripts/resilience-demo.mjs
```

**Should see** (about 1.5 minutes; the 503s are on purpose):

```text
The payment company is slow
  Pay          half within    30 ms   95% within  2039 ms   329 × 503
  My bookings  half within    21 ms   95% within    30 ms   329 × 200
The payment company is failing
  Pay          half within    28 ms   95% within    34 ms   6 × 200, 324 × 503
Redis hangs (docker pause)
  Checkout     half within   274 ms   95% within  2273 ms   329 × 503
  My bookings  half within   266 ms   95% within  1339 ms   329 × 200
```

**Compare without circuit breakers:**

```powershell
$env:BREAKERS="false"; docker compose --profile app up -d --scale main-service=2 main-service payment-service
node scripts/resilience-demo.mjs
Remove-Item Env:BREAKERS; docker compose --profile app up -d --scale main-service=2 main-service payment-service
```

Wait until both services are `healthy` before each run. **Should see:** half of the payments take over 3.7 s, half of the checkouts over 5 s, and "My bookings" over 2 s while Redis hangs.

**If you stop the script halfway:** `docker unpause ticketing-redis-1`. The fake gateway is normal again after `docker compose restart fake-gateway`.

**Say:** "Slow is worse than down: waiting requests use up threads and DB connections, so even pages that don't need Redis get slow. The breaker notices, fails at once, and tries again every few seconds. Building it, I found that Redis still runs holds that timed out once it wakes up, so their clean-up has to bypass the breaker."

---

### Demo 13: the read replica

**What:** match pages come from a copy of the database. The copy falls behind, then dies under load. The last part measures what it would cost if every booking waited for the copy.

```powershell
node scripts/replica-demo.mjs
```

**Should see:**

```text
1. The replica falls behind (replay paused)
  renamed on the primary; readers see: Mumbai
  after 4.6 s readers see: Renamed (too far behind, so the primary answers)

2. The replica dies under load (40 readers)
  2640 × 200; slowest 807 ms

3. What waiting for the replica would cost (one-row transactions, 8 connections, 5 s each)
  asynchronous (what we use)   2.319 ms per commit, 3450 per second
  synchronous                  3.839 ms per commit, 2084 per second
  synchronous, replica stopped: the write hangs (gave up after 3 s)
```

**If you stop the script halfway:** run these three, in this order. The second one matters most: without it, every booking may hang.

```powershell
docker start ticketing-postgres-replica-1
docker exec ticketing-postgres-1 psql -U ticketing -d ticketing -c "ALTER SYSTEM RESET synchronous_standby_names" -c "SELECT pg_reload_conf()"
docker exec ticketing-postgres-replica-1 psql -U ticketing -d ticketing -c "SELECT pg_wal_replay_resume()"
```

If you stopped it during part 1, the home team may still be called "Renamed" (`UPDATE matches SET home_team = …` on the primary).

**Say:** "Only reads that may be a little old go to the replica, and I mark them by hand. The page right after paying always reads the primary. The app measures the lag every second and stops using a replica that's more than 5 seconds behind."

### Demo 14: restore deleted bookings

**What:** all bookings are deleted by mistake. A separate server restores them as they were one second before. It uses a copy of the bookings, so your data is safe.

```powershell
node scripts/restore-drill.mjs
```

**Should see** (your counts differ):

```text
full backup        20261226T045434-full  58M
incremental backup 20261226T045437-incr  14M
before            380 bookings, 624100.00 INR
after the mistake 0 bookings, 0 INR
restored to 04:54:41 UTC in 3.8 s: 380 bookings, 624100.00 INR  ✔ nothing lost
```

**Only a backup:** `docker compose exec postgres sh /scripts/backup.sh full` (or `incr`). The last two full backups are kept.

**Say:** "A replica doesn't help here: it copies the DELETE within milliseconds. A backup plus the archived log can go back to any second. And a backup counts only once you've restored it, so the drill is a script."

### Demo 15: partitioning

**What:** 3 million bookings, as one table and split by month, in a throwaway server.

```powershell
node scripts/partition-lab.mjs
```

**Should see:**

| | One table | Partitions |
| --- | --- | --- |
| Revenue of one month | 191 ms | 9 ms (reads 1 of 36) |
| One user's history | 0.7 ms | 3.2 ms (searches all 36) |
| Remove the oldest month | 194 ms, plus a VACUUM | 4 ms |
| Unique key without the date | works | error |

**Say:** "Partitioning helps when queries filter by the partition column or when old data is dropped in bulk. Our most common query, one user's bookings, would get slower, and the idempotency key couldn't be unique any more. So I tested it and left it out."

### Demo 16: how many database connections

**What:** the same load against one main-service instance with different pool sizes. It takes about 10 minutes, mostly warm-up.

```powershell
node scripts/pool-bench.mjs
```

**Should see:**

```text
pool   2     324 requests/s   half within   509 ms   99% within  1495 ms
pool   5     602 requests/s   half within   280 ms   99% within   979 ms
pool  10     899 requests/s   half within   190 ms   99% within   735 ms
pool  20    1107 requests/s   half within   165 ms   99% within   476 ms
pool  50    1004 requests/s   half within   184 ms   99% within   510 ms
```

Close other programs first; the numbers depend on the laptop. The script removes its bookings and starts two instances again. Bookings still on hold at the end expire by themselves.

**Say:** "More connections don't mean more speed: beyond 20 they only wait for each other. My first run was misleading, because it measured a cold JVM. I noticed because the database was idle while the app used 10 cores."

### Demo 17: deploy under load

**What:** a production-like stack is updated while 12 people browse and book. Then two broken versions are deployed, and both are stopped before they replace the old one. It takes about 8 minutes.

**Needs:** a version published by CI. Its commit id is the long one, from `git rev-parse HEAD` or from the summary page of the CI run.

```powershell
docker compose --profile app stop          # both stacks use the same ports
node scripts/deploy.mjs <commit id>        # first time: creates the secrets, downloads the images
node scripts/deploy-demo.mjs
```

Open http://localhost:8090. There is no fixed login code here: read it with `docker compose -p ticketing-prod logs auth-service`.

**Should see** (shortened):

```text
── Deploying a good version of every service
   main-service: watching … for 20 s with real traffic
   main-service: … is fine (229 requests, 0 failed)
   users during "a good version of every service": read 1478 ok · checkout 739 ok · release 738 ok
── Deploying a version that can't start
✘ main-service rolled back: it crashes at start. main-service runs demo-good
── Deploying a version that starts, but can't reach Redis
✘ main-service rolled back: a simple page takes more than 3 s. main-service runs demo-good
   users during "…": read 542 ok · checkout 2 504, 269 ok · release 2 504, 267 ok
```

The few 504s in the last part are the price of testing with real traffic: the canary got some checkouts before it was removed.

**Roll back by hand:** deploy the older commit id. `node scripts/deploy.mjs status` lists the last five. `node scripts/deploy-demo.mjs good 4` repeats only the good deployment, to catch rare failures: 0 of 13,964 requests failed.

**Back to development:** `docker compose -p ticketing-prod stop`, then start the usual way.

**Say:** "A health check only says that the app started. The version without Redis was healthy, and my first canary check even let it through. Now the canary must also answer real pages in time, and I compare its error rate."

---

## 3. Automated tests

| What | Folder | Command | Should see |
| --- | --- | --- | --- |
| Backend, with real Postgres, Redis and RabbitMQ in containers | `backend/` | `mvn verify` | 8 (messaging) + 123 (main) + 19 (payment) + 3 (notification) + 7 (auth) + 12 (gateway) tests, 0 failures |
| Frontend logic | `frontend/` | `npm test` | `25 passed` |
| Frontend lint | `frontend/` | `npm run lint` | `No fixes applied` |
| Whole app in a real browser (needs the Docker setup) | `frontend/` | `$env:BASE_URL="http://localhost:8090"; npm run e2e` | `7 passed` |

- **What they're for:** the backend tests include the seat race with each locking strategy; the browser tests cover booking, live updates in two browsers, the fallback to polling, and the waiting room.
- The browser tests create a new user each time and keep 2 paid seats per run.
- The counts grow as the project does.
- GitHub runs all of this for every push to `main` and every pull request (`.github/workflows/ci.yml`).

---

## 4. Problems

| Problem | Fix |
| --- | --- |
| `checkout: 422`, or Demo 3 fails with 422 | The test user probably already has 6 seats for this match. Release the ones on hold in "My bookings"; paid seats can't be released yet. |
| Demo 2 shows 50 × 409 | Someone already holds that seat. Use another number, e.g. `501`. |
| `network ticketing_edge not found` | The Docker setup isn't running. See section 1. |
| 502 for everything | The gateway is down or still starting: `docker compose --profile app ps`. A recreated container is found by itself within 5 s. |
| `login: 401` from a script | The fixed code isn't on. Use the Docker setup, or set `AUTH_OTP_FIXED_CODE=000000` for `AuthApplication`. |
| 401 in Demo 7 or 9 where you expect 200 or 403 | `$login` is older than 15 minutes. Run the first lines of Demo 3 again. |
| `the development stack is running` | Both stacks use the same ports. `docker compose --profile app stop`, then deploy. The other way round: `docker compose -p ticketing-prod stop`. |
| Seats update only every ~2 seconds | The live connection is down, so the page is polling. Restart the backend so it runs the current code. |
| `Read replica not in use` in main-service's log | The replica is down or behind; the app works without it. `docker compose logs postgres-replica` says why. If it says that a WAL segment was removed, or the `pgdata` volume is new, copy it again: `docker compose rm -sf postgres-replica`, `docker volume rm ticketing_pgreplicadata`, `docker compose up -d`. |
| 503 `DATABASE_BUSY` | No free database connection within 2 seconds, or Postgres is down. |
| Tests: "Could not find a valid Docker environment" | Docker isn't running, or two test runs started at the same moment. Run again. |
