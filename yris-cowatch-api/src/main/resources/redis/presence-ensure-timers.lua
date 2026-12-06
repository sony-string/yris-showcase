-- 타이머 확인 — 방의 지금 상태에 맞게 빈 방·유예 원소를 건다. 몇 번 불러도 결과가 같다.
--
-- 확장으로 연결한 회원이 0이고(비회원 연결은 세지 않는다) 빈 방 원소가 없으면 건다. 유예 기록이 지금 방장과 어긋나면
-- 지운다. 지금 방장의 연결이 있으면 유예를 지우고, 없고 유예 기록도 없으면 유예를 건다 — 빈 방 원소 유무와 무관하다.
--
-- KEYS[1] 252 방 상태 hash  KEYS[2] users hash  KEYS[3] host-grace hash  KEYS[4] timers zset  KEYS[5] rooms set
-- KEYS[6] host-stale hash  KEYS[7] guests set
-- ARGV[1] roomId  ARGV[2] 빈 방 마감  ARGV[3] 유예 마감  ARGV[4] 지금(epoch ms)
-- ARGV[5] 새로 거는 유예의 원인 — 방을 만들 때면 created(유예 기록에 적는다), 그 밖은 
-- 반환 {결과 ENSURED·ABSENT, 빈 방 걸음 0·1, 유예 걸음 0·1, HLEN users}

-- 지금 방장 버전보다 뒤처진 유예를 지우거나 덮기 전에 방 단위 복구 표시(유예 버전 → 부재 방장)와 복구 원소를 남긴다 —
-- 그 유예의 위임이 반영됐는데 교체 뒤 처리가 빠졌을 수 있어, 스윕이 방 처리 잠금 아래에서 빠진 기록·방송을 잇는다.
local function mark_stale(grace_key, stale_key, timers_key, room, current_version, due)
  local grace = redis.call('HMGET', grace_key, 'absentHost', 'hostVersion')
  if grace[1] and grace[2] and current_version and tonumber(current_version) > tonumber(grace[2]) then
    redis.call('HSET', stale_key, grace[2], grace[1])
    redis.call('ZADD', timers_key, 'LT', due, 'stale:' .. room)
  end
end

-- 확장으로 연결한 회원 수 — users 필드 중 비회원 표시에 없는 사용자.
local function members_connected(users_key, guests_key)
  if redis.call('SCARD', guests_key) == 0 then
    return redis.call('HLEN', users_key)
  end
  local count = 0
  for _, user in ipairs(redis.call('HKEYS', users_key)) do
    if redis.call('SISMEMBER', guests_key, user) == 0 then
      count = count + 1
    end
  end
  return count
end

if redis.call('EXISTS', KEYS[1]) == 0 then
  return {'ABSENT', 0, 0, 0}
end
redis.call('SADD', KEYS[5], ARGV[1])
local viewers = redis.call('HLEN', KEYS[2])
local empty_started = 0
if members_connected(KEYS[2], KEYS[7]) == 0 and not redis.call('ZSCORE', KEYS[4], 'empty:' .. ARGV[1]) then
  redis.call('ZADD', KEYS[4], ARGV[2], 'empty:' .. ARGV[1])
  empty_started = 1
end

local host = redis.call('HMGET', KEYS[1], 'hostId', 'hostVersion')
local grace = redis.call('HMGET', KEYS[3], 'absentHost', 'hostVersion')
if grace[1] and (grace[1] ~= host[1] or grace[2] ~= host[2]) then
  mark_stale(KEYS[3], KEYS[6], KEYS[4], ARGV[1], host[2], ARGV[4])
  redis.call('DEL', KEYS[3])
  redis.call('ZREM', KEYS[4], 'grace:' .. ARGV[1])
end
local grace_started = 0
if tonumber(redis.call('HGET', KEYS[2], host[1]) or '0') > 0 then
  redis.call('DEL', KEYS[3])
  redis.call('ZREM', KEYS[4], 'grace:' .. ARGV[1])
elseif redis.call('EXISTS', KEYS[3]) == 0 then
  redis.call('HSET', KEYS[3], 'absentHost', host[1], 'hostVersion', host[2], 'held', '0')
  if ARGV[5] == 'created' then
    redis.call('HSET', KEYS[3], 'cause', 'created')
  end
  redis.call('ZADD', KEYS[4], ARGV[3], 'grace:' .. ARGV[1])
  grace_started = 1
end
return {'ENSURED', empty_started, grace_started, viewers}
