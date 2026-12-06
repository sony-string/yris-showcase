-- 위임 완료 — 위임 처리기가 방장 교체 뒤 같은 잠금 안에서 부른다.
--
-- 유예 기록이 넘겨받은 (부재 방장, 버전) 그대로일 때만 지운다 — 그 사이 방장 변경 리스너가 새 방장의 유예를 걸었으면
-- 건드리지 않는다. 그 뒤 유예 기록이 없고 지금 방장의 연결이 없으면 새 방장의 유예를 곧바로 건다. 방장 변경 리스너가 이 유예를
-- 낡았다며 복구 표시로 남겼으면 그 표시도 지운다 — 기록과 방장 변경 사건은 이 위임이 이미 냈다.
--
-- 단 그보다 앞선 버전의 표시가 남아 있으면 이 유예를 표시로 남긴다 — 앞 칸 표시의 다음 방장이 이 유예의 부재 방장이라, 지우면 앞
-- 칸의 기록 단서가 사라진다. 리스너가 이미 남겼으면 지우지 않고, 리스너가 실패해 유예가 그대로면 지우기 전에 직접 적고 복구
-- 원소를 지금으로 당긴다. 나중에 다시 처리돼도 기록은 (방, 버전) 한 행, 방송은 선점이 거른다.
--
-- KEYS[1] 252 방 상태 hash  KEYS[2] users hash  KEYS[3] host-grace hash  KEYS[4] timers zset
-- KEYS[5] host-stale hash
-- ARGV[1] roomId  ARGV[2] 부재 방장  ARGV[3] 유예 때 방장 버전  ARGV[4] 유예 마감  ARGV[5] 지금(epoch ms)
-- 반환 {부재 방장 연결 수, 새 유예 0·1}

local absent_connections = tonumber(redis.call('HGET', KEYS[2], ARGV[2]) or '0')
local earlier = false
for _, version in ipairs(redis.call('HKEYS', KEYS[5])) do
  if tonumber(version) < tonumber(ARGV[3]) then
    earlier = true
    break
  end
end
local grace = redis.call('HMGET', KEYS[3], 'absentHost', 'hostVersion')
if grace[1] == ARGV[2] and grace[2] == ARGV[3] then
  if earlier then
    redis.call('HSET', KEYS[5], ARGV[3], ARGV[2])
    redis.call('ZADD', KEYS[4], 'LT', ARGV[5], 'stale:' .. ARGV[1])
  end
  redis.call('DEL', KEYS[3])
  redis.call('ZREM', KEYS[4], 'grace:' .. ARGV[1])
end
if not earlier and redis.call('HGET', KEYS[5], ARGV[3]) == ARGV[2] then
  redis.call('HDEL', KEYS[5], ARGV[3])
  if redis.call('HLEN', KEYS[5]) == 0 then
    redis.call('ZREM', KEYS[4], 'stale:' .. ARGV[1])
  end
end

local started = 0
if redis.call('EXISTS', KEYS[1]) == 1 and redis.call('EXISTS', KEYS[3]) == 0 then
  local host = redis.call('HMGET', KEYS[1], 'hostId', 'hostVersion')
  if tonumber(redis.call('HGET', KEYS[2], host[1]) or '0') == 0 then
    redis.call('HSET', KEYS[3], 'absentHost', host[1], 'hostVersion', host[2], 'held', '0')
    redis.call('ZADD', KEYS[4], ARGV[4], 'grace:' .. ARGV[1])
    started = 1
  end
end
return {absent_connections, started}
