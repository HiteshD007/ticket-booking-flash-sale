-- Compare-and-delete: remove a hold only if it still belongs to this booking. If it expired and
-- someone else took the seat, their hold stays.
-- KEYS[1] = holds:{matchId}   KEYS[2..] = hold:{matchId}:seatIndex
-- ARGV    = bookingId, seatIndex...  (ARGV[i] belongs to KEYS[i])
-- Returns the seat indexes that have no hold now (released here, or already expired)

local free = {}
for i = 2, #KEYS do
  local owner = redis.call('GET', KEYS[i])
  if owner == ARGV[1] then
    redis.call('DEL', KEYS[i])
    redis.call('ZREM', KEYS[1], ARGV[i])
    owner = false
  end
  if not owner then free[#free + 1] = ARGV[i] end
end
return free
