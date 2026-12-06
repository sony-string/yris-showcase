#!lua
-- start: queued → running (SPEC-FDH-112-api §5.2). traceId가 같을 때만(LD-21 세대 검사).
-- KEYS[1] chat   ARGV[1] seq   ARGV[2] traceId
-- 반환 ok | rejected
local p = 'msg:' .. ARGV[1] .. ':'
local v = redis.call('HMGET', KEYS[1], p .. 'status', p .. 'traceId')
if v[1] == 'queued' and v[2] == ARGV[2] then
  redis.call('HSET', KEYS[1], p .. 'status', 'running')
  return 'ok'
end
return 'rejected'
