-- Fills the free places from the front of the queue. Atomic, so several instances can run it at the same time
-- without ever letting in too many.
-- KEYS = queue, active, deadline (see waiting-room.lua)   ARGV = nowMs, maxActive, graceMs, shoppingMs
-- Returns how many were let in.

local now = tonumber(ARGV[1])
redis.call('ZREMRANGEBYSCORE', KEYS[2], '-inf', now)   -- closed the page, or time is up
redis.call('ZREMRANGEBYSCORE', KEYS[3], '-inf', now)

local free = tonumber(ARGV[2]) - redis.call('ZCARD', KEYS[2])
if free <= 0 then return 0 end
local next = redis.call('ZPOPMIN', KEYS[1], free)      -- {user, order, user, order, …}
for i = 1, #next, 2 do
  redis.call('ZADD', KEYS[2], now + tonumber(ARGV[3]), next[i])
  redis.call('ZADD', KEYS[3], now + tonumber(ARGV[4]), next[i])
end
if #next > 0 then
  redis.call('PEXPIRE', KEYS[2], ARGV[4])
  redis.call('PEXPIRE', KEYS[3], ARGV[4])
end
return #next / 2
