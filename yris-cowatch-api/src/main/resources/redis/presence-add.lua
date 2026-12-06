-- 연결 추가 — (연결, 방) 쌍 하나를 접속 상태에 더한다. 같은 쌍을 다시 넣으면 아무것도 바꾸지 않는다.
--
-- 방장이 들어오면 유예·보류를 지운다 — 그 유예의 부재 방장이 돌아온 것일 때만 유예 해소로 알리고, 방을 만들 때 건 유예면 그
-- 원인도 알린다. 보류 중(held=1)에 방장이 아닌 회원의 첫 연결이 오면 해소 대상으로 적고
-- 유예 원소를 지금으로 당겨 다음 스윕이 위임 처리기를 부르게 한다. 사용자의 첫 연결이면 확인 발행을 예약한다.
-- 사용자의 첫 확장 연결이고 채팅 전용 연결도 없으면(그 방 연결 0 → 1) 첫 연결 시각을 덮어쓴다(FDH-352 체류시간).
--
-- 비회원 연결이면 그 사용자를 비회원 표시(guests)에 적는다. 비회원은 빈 방 원소를 지우지 않고 보류의 해소 대상도 되지 않는다 —
-- 빈 방은 확장으로 연결한 회원이 0명인 방이다.
--
-- KEYS[1] 252 방 상태 hash  KEYS[2] users hash  KEYS[3] conns hash  KEYS[4] host-grace hash
-- KEYS[5] timers zset        KEYS[6] rooms set   KEYS[7] 이 서버 instance 색인 set  KEYS[8] host-stale hash
-- KEYS[9] web-users hash      KEYS[10] since hash(userId → 첫 연결 epoch ms)  KEYS[11] guests set
-- ARGV[1] roomId  ARGV[2] connectionId  ARGV[3] userId  ARGV[4] instanceId
-- ARGV[5] 지금(epoch ms)  ARGV[6] 예약 시각(지금 + 예약 지연)  ARGV[7] 비회원 연결 1·0
-- 반환 {결과 ADDED·EXISTS·ROOM_ABSENT, 사용자 첫 연결 0·1, HLEN users, 유예 해소 0·1, 해소한 유예의 원인(created 또는 '')}

-- 지금 방장 버전보다 뒤처진 유예를 지우거나 덮기 전에 방 단위 복구 표시(유예 버전 → 부재 방장)와 복구 원소를 남긴다 —
-- 그 유예의 위임이 반영됐는데 교체 뒤 처리가 빠졌을 수 있어, 스윕이 방 처리 잠금 아래에서 빠진 기록·방송을 잇는다.
local function mark_stale(grace_key, stale_key, timers_key, room, current_version, due)
  local grace = redis.call('HMGET', grace_key, 'absentHost', 'hostVersion')
  if grace[1] and grace[2] and current_version and tonumber(current_version) > tonumber(grace[2]) then
    redis.call('HSET', stale_key, grace[2], grace[1])
    redis.call('ZADD', timers_key, 'LT', due, 'stale:' .. room)
  end
end

if redis.call('EXISTS', KEYS[1]) == 0 then
  return {'ROOM_ABSENT', 0, 0, 0, ''}
end
if redis.call('HEXISTS', KEYS[3], ARGV[2]) == 1 then
  return {'EXISTS', 0, redis.call('HLEN', KEYS[2]), 0, ''}
end

local guest = ARGV[7] == '1'
if guest then
  redis.call('SADD', KEYS[11], ARGV[3])
end
redis.call('HSET', KEYS[3], ARGV[2], ARGV[3] .. '|' .. ARGV[4])
local count = redis.call('HINCRBY', KEYS[2], ARGV[3], 1)
redis.call('SADD', KEYS[7], ARGV[1] .. '|' .. ARGV[2])
redis.call('SADD', KEYS[6], ARGV[1])
if not guest then
  redis.call('ZREM', KEYS[5], 'empty:' .. ARGV[1])
end
if count == 1 and redis.call('HEXISTS', KEYS[9], ARGV[3]) == 0 then
  redis.call('HSET', KEYS[10], ARGV[3], ARGV[5])
end

local host = redis.call('HMGET', KEYS[1], 'hostId', 'hostVersion')
local resolved = 0
local cause = ''
if ARGV[3] == host[1] then
  local grace = redis.call('HMGET', KEYS[4], 'absentHost', 'cause')
  if grace[1] == ARGV[3] then
    resolved = 1
    cause = grace[2] or ''
  end
  mark_stale(KEYS[4], KEYS[8], KEYS[5], ARGV[1], host[2], ARGV[5])
  redis.call('DEL', KEYS[4])
  redis.call('ZREM', KEYS[5], 'grace:' .. ARGV[1])
elseif count == 1 and not guest and redis.call('HGET', KEYS[4], 'held') == '1' then
  redis.call('HSETNX', KEYS[4], 'resolveTo', ARGV[3])
  redis.call('ZADD', KEYS[5], ARGV[5], 'grace:' .. ARGV[1])
end
if count == 1 then
  redis.call('ZADD', KEYS[5], 'GT', ARGV[6], 'vc:' .. ARGV[1])
end
return {'ADDED', count == 1 and 1 or 0, redis.call('HLEN', KEYS[2]), resolved, cause}
