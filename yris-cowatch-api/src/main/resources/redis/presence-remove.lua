-- 연결 제거 — (연결, 방) 쌍 하나를 접속 상태에서 뺀다. 없는 쌍이면 아무것도 바꾸지 않는다.
--
-- 방 상태가 있을 때만 타이머를 건다: 확장으로 연결한 회원이 0이면 빈 방 원소(있으면 그대로 — 비회원 연결은 세지 않는다),
-- 방장의 마지막 연결이면 유예 기록과 유예 원소(이미 그 방장의 유예·보류가 있으면 그대로), 사용자의 마지막 연결이면 확인
-- 발행 예약. 끝난 방은 쌍만 뺀다.
-- 사용자의 마지막 확장 연결이고 채팅 전용 연결도 없으면(그 방 연결 1 → 0) 첫 연결 시각을 꺼내 지운다(FDH-352 체류시간).
--
-- KEYS[1] 252 방 상태 hash  KEYS[2] users hash  KEYS[3] conns hash  KEYS[4] host-grace hash
-- KEYS[5] timers zset        KEYS[6] 이 서버 instance 색인 set  KEYS[7] host-stale hash
-- KEYS[8] web-users hash      KEYS[9] since hash  KEYS[10] guests set
-- ARGV[1] roomId  ARGV[2] connectionId  ARGV[3] 빈 방 마감  ARGV[4] 유예 마감  ARGV[5] 예약 시각
-- 반환 {결과 REMOVED·ABSENT, 사용자 마지막 연결 0·1, HLEN users, 유예 시작 0·1, 빈 방 시작 0·1,
--       꺼낸 첫 연결 epoch ms(없으면 0)}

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

local value = redis.call('HGET', KEYS[3], ARGV[2])
if not value then
  return {'ABSENT', 0, redis.call('HLEN', KEYS[2]), 0, 0, 0}
end

local user = string.match(value, '^([^|]*)|')
redis.call('HDEL', KEYS[3], ARGV[2])
redis.call('SREM', KEYS[6], ARGV[1] .. '|' .. ARGV[2])
local last = 0
if redis.call('HINCRBY', KEYS[2], user, -1) <= 0 then
  redis.call('HDEL', KEYS[2], user)
  last = 1
end
local since = 0
if last == 1 and redis.call('HEXISTS', KEYS[8], user) == 0 then
  since = tonumber(redis.call('HGET', KEYS[9], user) or '0')
  redis.call('HDEL', KEYS[9], user)
end

local grace_started, empty_started = 0, 0
if redis.call('EXISTS', KEYS[1]) == 1 then
  if members_connected(KEYS[2], KEYS[10]) == 0 then
    empty_started = redis.call('ZADD', KEYS[5], 'NX', ARGV[3], 'empty:' .. ARGV[1])
  end
  local host = redis.call('HMGET', KEYS[1], 'hostId', 'hostVersion')
  if last == 1 and user == host[1] then
    local absent = redis.call('HGET', KEYS[4], 'absentHost')
    if absent ~= host[1] then
      mark_stale(KEYS[4], KEYS[7], KEYS[5], ARGV[1], host[2], ARGV[5])
      redis.call('DEL', KEYS[4])
      redis.call('HSET', KEYS[4], 'absentHost', user, 'hostVersion', host[2], 'held', '0')
      redis.call('ZADD', KEYS[5], ARGV[4], 'grace:' .. ARGV[1])
      grace_started = 1
    end
  end
  if last == 1 then
    redis.call('ZADD', KEYS[5], 'GT', ARGV[5], 'vc:' .. ARGV[1])
  end
end
return {'REMOVED', last, redis.call('HLEN', KEYS[2]), grace_started, empty_started, since}
