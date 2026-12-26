-- Hold every seat or none. Redis runs a script atomically, so no other client can act between the check and the SETs.
-- KEYS[1] = holds:{matchId} (ZSET: seatIndex → expiry ms)   KEYS[2..] = hold:{matchId}:seatIndex
-- ARGV    = bookingId, ttlMs, expiresAtMs, nowMs, seatIndex...  (ARGV[i + 3] belongs to KEYS[i])
-- Returns 1 = all held, 0 = at least one was taken (nothing written)

for i = 2, #KEYS do
  if redis.call('EXISTS', KEYS[i]) == 1 then return 0 end
end

-- The hold keys expire by themselves; ZSET members don't, so drop the expired ones here.
redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', ARGV[4])

for i = 2, #KEYS do
  redis.call('SET', KEYS[i], ARGV[1], 'PX', ARGV[2])
  redis.call('ZADD', KEYS[1], ARGV[3], ARGV[i + 3])
end

-- The ZSET lives as long as its longest hold, so a finished match leaves nothing behind.
if redis.call('PTTL', KEYS[1]) < tonumber(ARGV[2]) then
  redis.call('PEXPIRE', KEYS[1], ARGV[2])
end
return 1
