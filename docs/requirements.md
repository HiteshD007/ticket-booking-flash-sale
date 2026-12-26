# Requirements

The final spec. The reasoning behind each choice is in [notes/phase-0-foundations.md](notes/phase-0-foundations.md), and the decisions in [DECISIONS.md](DECISIONS.md).

## Functional requirements

### User

| # | Requirement | Phase built |
| --- | --- | --- |
| F1 | Sign up and log in, with **phone OTP verification** (one account per phone) | 7 |
| F2 | Browse upcoming matches (teams, venue, date, sale status) | 1, 5 |
| F3 | Open a match and see the 2D seat map with each seat's status (available / held / booked) | 5 |
| F4 | Hover a seat to see price, stand, active sale discount and other metadata | 5 |
| F5 | Select and deselect seats (client-side only, no hold yet) | 5 |
| F6 | **Checkout** holds the selected seats atomically for 10 minutes; fails with 409 if any seat is taken | 3 |
| F7 | See seat status change live (held / booked / released) | 6 |
| F8 | Pay for held seats. Success confirms the booking. A failed payment can be tried again until the hold expires, then the seats are released (D-040). | 8 |
| F9 | Get a confirmation (email/notification) with the ticket | 8 |
| F10 | See booking history | 1 |
| F11 | Cancel a booking and get a refund according to the match's refund policy | later |

### Admin

| # | Requirement | Phase built |
| --- | --- | --- |
| A1 | Create and edit stadiums and seat layouts (stands, rows, seats, price categories) | 2 |
| A2 | Create matches and assign a stadium | 1 |
| A3 | Create a flash sale: time window, discount or price, seats covered | 3 |
| A4 | Set the refund policy per match (time-based tiers) | later |
| A5 | See sales stats (seats sold, revenue) | 11 |

### Business rules

| # | Rule |
| --- | --- |
| R1 | Max **6 seats per booking** and **6 seats per user per match** |
| R2 | A seat hold lasts **10 min**, then the seats are released automatically |
| R3 | A seat can be held or booked by **only one** user at a time (never double-booked) |
| R4 | Flash sale starts as first-come-first-served; the admin can switch on a virtual waiting room per match (D-045 to D-047) |
| R5 | Example refund tiers: more than 7 days → 90%, 2–7 days → 50%, under 48 h → 0% (stored as data) |

## Non-functional requirements

| # | Category | Target | Notes |
| --- | --- | --- | --- |
| N1 | Scale | **100K concurrent users** at sale open | Built up step by step from 1 user. Seats per match come from real stadium capacities (about 30K–132K). |
| N2 | Latency (p99) | Match list < 100 ms · seat map < 200 ms · seat hold < 200 ms | During a flash sale: < 200 ms / < 500 ms / **< 1 s**. Waiting-room time is excluded. |
| N3 | Availability | **99.9%** for booking and browsing (≤ 43 min a month) | Booking moves to 99.99% later (D-007). Measured mainly during the sale window. |
| N4 | Consistency | **Strong:** hold, booking, seat limit, payment status. **Eventual:** match list, seat map, search. | CP for writes that change ownership or money, AP for reads |
| N5 | Durability | Confirmed bookings: **RPO = 0** (Postgres; not fully met with one asynchronous replica, D-052). Seat holds: **RPO ≈ 1 s** (Redis AOF everysec + replica). | Postgres confirmation is the final guard (D-006) |
