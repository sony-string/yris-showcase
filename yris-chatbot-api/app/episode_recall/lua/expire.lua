#!lua
-- expire: queued·running → timed_out (SPEC §5.2). 예약 해제, 차감 없음.
--   작업이 부르는 만료(job): traceId 일치
--   조회가 부르는 만료(reaper): now ≥ deadlineAt
-- KEYS[1] chat   KEYS[2] resv
-- ARGV[1] seq   ARGV[2] job | reaper   ARGV[3] traceId   ARGV[4] now(ms)   ARGV[5] chatId
-- 반환 ok | rejected
local p = 'msg:' .. ARGV[1] .. ':'
local v = redis.call('HMGET', KEYS[1], p .. 'status', p .. 'traceId', p .. 'deadlineAt')
if v[1] ~= 'queued' and v[1] ~= 'running' then return 'rejected' end
if ARGV[2] == 'job' then
  if v[2] ~= ARGV[3] then return 'rejected' end
elseif not v[3] or tonumber(ARGV[4]) < tonumber(v[3]) then
  return 'rejected'
end
redis.call('HSET', KEYS[1], p .. 'status', 'timed_out', p .. 'error', 'recall-timeout')
redis.call('ZREM', KEYS[2], ARGV[5])
return 'ok'
