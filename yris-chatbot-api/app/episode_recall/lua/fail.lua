#!lua
-- fail: queued·running → failed (SPEC §5.2). traceId가 같을 때만. 예약 해제, 차감 없음.
-- KEYS[1] chat   KEYS[2] resv
-- ARGV[1] seq   ARGV[2] traceId   ARGV[3] 오류 코드   ARGV[4] chatId
-- 반환 ok | rejected
local p = 'msg:' .. ARGV[1] .. ':'
local v = redis.call('HMGET', KEYS[1], p .. 'status', p .. 'traceId')
if (v[1] == 'queued' or v[1] == 'running') and v[2] == ARGV[2] then
  redis.call('HSET', KEYS[1], p .. 'status', 'failed', p .. 'error', ARGV[3])
  redis.call('ZREM', KEYS[2], ARGV[4])
  return 'ok'
end
return 'rejected'
