-- 주인 없는 쌍 정리 — 그 방 conns 중 instanceId에 생존 점수가 없는 쌍만 연결 제거 규칙으로 지운다.
--
-- 점수가 있으면 오래됐어도 건드리지 않는다(죽은 서버 정리 몫). 종료 정리 뒤에 끝난 추가 같은 누락분을 거둔다. 지운 뒤
-- 확장으로 연결한 회원이 0이면(비회원 연결은 세지 않는다) 빈 방 원소를 건다.
--
-- KEYS[1] 252 방 상태 hash  KEYS[2] users hash  KEYS[3] conns hash  KEYS[4] host-grace hash
-- KEYS[5] timers zset        KEYS[6] instances zset  KEYS[7] host-stale hash  KEYS[8] guests set
-- ARGV[1] roomId  ARGV[2] 빈 방 마감  ARGV[3] 유예 마감  ARGV[4] 예약 시각  ARGV[5] instance 색인 키 접두
-- 반환 {결과 CLEANED·ABSENT, 지운 쌍 수, 건 유예 0·1}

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
  return {'ABSENT', 0, 0}
end
local host = redis.call('HMGET', KEYS[1], 'hostId', 'hostVersion')
local conns = redis.call('HGETALL', KEYS[3])
local removed = 0
local reserve = false
local grace_started = 0
for i = 1, #conns, 2 do
  local conn = conns[i]
  local user, instance = string.match(conns[i + 1], '^([^|]*)|(.*)$')
  if not redis.call('ZSCORE', KEYS[6], instance) then
    redis.call('HDEL', KEYS[3], conn)
    redis.call('SREM', ARGV[5] .. instance .. ':conns', ARGV[1] .. '|' .. conn)
    removed = removed + 1
    if redis.call('HINCRBY', KEYS[2], user, -1) <= 0 then
      redis.call('HDEL', KEYS[2], user)
      reserve = true
      if user == host[1] and redis.call('HGET', KEYS[4], 'absentHost') ~= host[1] then
        mark_stale(KEYS[4], KEYS[7], KEYS[5], ARGV[1], host[2], ARGV[4])
        redis.call('DEL', KEYS[4])
        redis.call('HSET', KEYS[4], 'absentHost', user, 'hostVersion', host[2], 'held', '0')
        redis.call('ZADD', KEYS[5], ARGV[3], 'grace:' .. ARGV[1])
        grace_started = 1
      end
    end
  end
end
if removed > 0 and members_connected(KEYS[2], KEYS[8]) == 0 then
  redis.call('ZADD', KEYS[5], 'NX', ARGV[2], 'empty:' .. ARGV[1])
end
if reserve then
  redis.call('ZADD', KEYS[5], 'GT', ARGV[4], 'vc:' .. ARGV[1])
end
return {'CLEANED', removed, grace_started}
