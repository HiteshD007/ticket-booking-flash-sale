#!/usr/bin/env bash
# Race demo over real HTTP: N different users try to book the SAME seat at the same moment.
# Expected: exactly 1 × 201, the rest 409 SEATS_UNAVAILABLE.
#
# Needs the app running with auth.otp.fixed-code=000000 (set in Compose), so the script can log the users in.
# Usage (Git Bash, from backend/):  ./scripts/race-demo.sh [requests=50] [seatIndex=500] [server=http://localhost:8090]
set -euo pipefail

N=${1:-50}
SEAT=${2:-500}
API=${3:-http://localhost:8090}/api/v1
MATCH=00000000-0000-0000-0000-00000000b001
OUT=$(mktemp -d)
post() { curl -s -X POST -H "Content-Type: application/json" "$@"; }

# 1. Log in N users. Different ones, because one user's checkouts for a match are serialized on purpose (advisory lock).
login() {
  local phone; phone="+917000$(printf '%06d' "$1")"
  post "$API/auth/otp" -d "{\"phone\":\"$phone\"}" >/dev/null
  post "$API/auth/login" -d "{\"phone\":\"$phone\",\"code\":\"000000\"}" | sed -E 's/.*"accessToken":"([^"]+)".*/\1/' > "$OUT/$1.token"
}
echo "Logging in $N users …"
for i in $(seq 1 "$N"); do login "$i" & done; wait

# 2. Fire all N requests in parallel (each in the background with &, then wait for all).
echo "Sending $N concurrent checkouts for seat $SEAT …"
for i in $(seq 1 "$N"); do
  post -o "$OUT/$i.json" -w "%{http_code}\n" "$API/bookings" -H "Authorization: Bearer $(cat "$OUT/$i.token")" \
       -H "Idempotency-Key: race-$(date +%s%N)-$i" -d "{\"matchId\":\"$MATCH\",\"seatIndexes\":[$SEAT]}" > "$OUT/$i.code" &
done
wait

# 3. Summary: count each status code, and show the winner.
echo; echo "status  count"
cat "$OUT"/*.code | sort | uniq -c | awk '{printf "%-7s %s\n", $2, $1}'
winner=$(grep -l '^201$' "$OUT"/*.code | head -1 || true)
[ -n "$winner" ] && { echo; echo "winner:"; cat "${winner%.code}.json"; echo; }
rejected=$(grep -l '^409$' "$OUT"/*.code | head -1 || true)
[ -n "$rejected" ] && { echo "a rejected one:"; cat "${rejected%.code}.json"; echo; }

# 4. The winner releases the seat, so the demo can be repeated.
if [ -n "$winner" ]; then
  id=$(sed -E 's/^\{"id":"([^"]+)".*/\1/' "${winner%.code}.json")
  post -o /dev/null -w "winner released the seat: %{http_code}\n" "$API/bookings/$id/release" -H "Authorization: Bearer $(cat "${winner%.code}.token")"
fi
rm -rf "$OUT"
