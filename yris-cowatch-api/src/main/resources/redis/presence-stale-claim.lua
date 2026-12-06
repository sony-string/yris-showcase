-- 복구 원소 판정 — 스윕이 방 처리 잠금을 잡은 뒤 부른다. PROCEED일 때만 위임 처리기를 부른다. 복구 표시는 지우지 않는다 —
-- 처리가 끝난 뒤 복구 완료 스크립트가 넘겨받은 표시만 지운다.
--
-- 방이 끝났으면 복구 표시와 원소를 지운다. 표시가 없으면 원소만 지운다.
--
-- KEYS[1] 252 방 상태 hash  KEYS[2] host-stale hash  KEYS[3] timers zset
-- ARGV[1] roomId  ARGV[2] 지금(epoch ms)
-- 반환 {GONE} · {NOT_DUE} · {ROOM_ABSENT} · {STALE}
--      · {PROCEED, 읽은 점수, 지금 방장, 지금 방장 버전, 유예 버전 1, 부재 방장 1, 유예 버전 2, 부재 방장 2, …}

local member = 'stale:' .. ARGV[1]
local score = redis.call('ZSCORE', KEYS[3], member)
if not score then
  return {'GONE'}
end
if tonumber(score) > tonumber(ARGV[2]) then
  return {'NOT_DUE'}
end
if redis.call('EXISTS', KEYS[1]) == 0 then
  redis.call('DEL', KEYS[2])
  redis.call('ZREM', KEYS[3], member)
  return {'ROOM_ABSENT'}
end
local marks = redis.call('HGETALL', KEYS[2])
if #marks == 0 then
  redis.call('ZREM', KEYS[3], member)
  return {'STALE'}
end
local host = redis.call('HMGET', KEYS[1], 'hostId', 'hostVersion')
local result = {'PROCEED', score, host[1] or '', host[2] or '0'}
for i = 1, #marks do
  result[#result + 1] = marks[i]
end
return result
