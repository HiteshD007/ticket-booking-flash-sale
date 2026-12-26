-- One user's place: optionally join, then report it. Atomic, so two tabs can't get two places.
-- KEYS[1] = queue:{matchId}     ZSET userId → order (below 1 = came early, random; from 1 on = arrival number)
-- KEYS[2] = active:{matchId}    ZSET userId → when the place is given away unless we hear from them again (ms)
-- KEYS[3] = deadline:{matchId}  ZSET userId → when their shopping time ends for good (ms)
-- KEYS[4] = seq:{matchId}       arrival counter
-- ARGV = userId, nowMs, graceMs, join (1/0), random number if early, '' otherwise, ttlMs
-- Returns {state, number, waiting}: 0 = not in the queue · 1 = waiting, people ahead · 2 = admitted, deadline

local user, now, grace = ARGV[1], tonumber(ARGV[2]), tonumber(ARGV[3])

local active = tonumber(redis.call('ZSCORE', KEYS[2], user) or 0)
if active > now then
  local deadline = tonumber(redis.call('ZSCORE', KEYS[3], user) or 0)
  redis.call('ZADD', KEYS[2], math.min(now + grace, deadline), user)   -- still here: keep the place
  return {2, string.format('%.0f', deadline), redis.call('ZCARD', KEYS[1])}
end

if ARGV[4] == '1' and not redis.call('ZSCORE', KEYS[1], user) then
  local order = ARGV[5]
  if order == '' then order = redis.call('INCR', KEYS[4]) end
  redis.call('ZADD', KEYS[1], order, user)
  redis.call('PEXPIRE', KEYS[1], ARGV[6])
  if redis.call('EXISTS', KEYS[4]) == 1 then redis.call('PEXPIRE', KEYS[4], ARGV[6]) end
end

local ahead = redis.call('ZRANK', KEYS[1], user)
if ahead then return {1, tostring(ahead), redis.call('ZCARD', KEYS[1])} end
return {0, '0', redis.call('ZCARD', KEYS[1])}
