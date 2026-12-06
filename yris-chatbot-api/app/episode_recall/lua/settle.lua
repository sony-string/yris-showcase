#!lua
-- settle: running → succeeded, 결과·발화·입력 수·확정 차감·예약 해제를 한 번에 (SPEC §5.2, LD-21)
-- KEYS[1] chat   KEYS[2] quota   KEYS[3] resv
-- ARGV[1] seq   ARGV[2] traceId   ARGV[3] result(JSON)   ARGV[4] turn
-- ARGV[5] related('1'|'0')   ARGV[6] text(JSON 문자열 리터럴)   ARGV[7] now(ms)
-- ARGV[8] 한도 창(ms)   ARGV[9] chatId
-- 반환 {code, used, windowStart}   code: ok | already | rejected
local chat, quota, resv = KEYS[1], KEYS[2], KEYS[3]
local p = 'msg:' .. ARGV[1] .. ':'

local function counts(code)
  local q = redis.call('HMGET', quota, 'used', 'windowStart')
  return {code, q[1], q[2]}
end

local v = redis.call('HMGET', chat, p .. 'status', p .. 'traceId')
if v[2] ~= ARGV[2] then return counts('rejected') end
if v[1] == 'succeeded' then return counts('already') end
if v[1] ~= 'running' then return counts('rejected') end

redis.call('HSET', chat, p .. 'status', 'succeeded', p .. 'result', ARGV[3], p .. 'turn', ARGV[4], 'turns', ARGV[4])
if ARGV[5] == '1' then
  -- 발화 목록(JSON 배열)에 이번 입력을 붙인다. 인코딩은 앱이 한 값을 그대로 쓴다.
  local u = redis.call('HGET', chat, 'utterances')
  if u == false or u == '[]' then
    u = '[' .. ARGV[6] .. ']'
  else
    u = string.sub(u, 1, -2) .. ',' .. ARGV[6] .. ']'
  end
  redis.call('HSET', chat, 'utterances', u)
end
if redis.call('HGET', chat, 'charged') == '0' then
  redis.call('HSET', chat, 'charged', '1')
  if redis.call('EXISTS', quota) == 0 then
    redis.call('HSET', quota, 'windowStart', ARGV[7], 'used', '1')
    redis.call('PEXPIREAT', quota, tonumber(ARGV[7]) + tonumber(ARGV[8]))
  else
    redis.call('HINCRBY', quota, 'used', 1)
  end
end
redis.call('ZREM', resv, ARGV[9])
return counts('ok')
