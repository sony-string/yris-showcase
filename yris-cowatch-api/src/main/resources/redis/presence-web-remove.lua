-- 채팅 전용 연결 제거 — (연결, 방) 쌍 하나를 채팅 전용 집계에서 뺀다. 없는 쌍이면(확장 연결 포함) 아무것도 바꾸지 않는다.
--
-- 유예 기록·빈 방·유예 원소는 건드리지 않는다. 방 상태가 있고 사용자의 마지막 채팅 전용 연결이면 확인 발행을 예약한다.
-- 끝난 방은 쌍만 뺀다. 사용자의 마지막 채팅 전용 연결이고 확장 연결도 없으면(그 방 연결 1 → 0) 첫 연결 시각을 꺼내 지운다
-- (FDH-352 체류시간).
--
-- KEYS[1] 252 방 상태 hash  KEYS[2] web-users hash  KEYS[3] web-conns hash  KEYS[4] timers zset
-- KEYS[5] 이 서버 채팅 전용 색인 set  KEYS[6] users hash  KEYS[7] since hash
-- ARGV[1] roomId  ARGV[2] connectionId  ARGV[3] 예약 시각
-- 반환 {결과 REMOVED·ABSENT, 사용자 마지막 연결 0·1, 꺼낸 첫 연결 epoch ms(없으면 0)}

local value = redis.call('HGET', KEYS[3], ARGV[2])
if not value then
  return {'ABSENT', 0, 0}
end

local user = string.match(value, '^([^|]*)|')
redis.call('HDEL', KEYS[3], ARGV[2])
redis.call('SREM', KEYS[5], ARGV[1] .. '|' .. ARGV[2])
local last = 0
if redis.call('HINCRBY', KEYS[2], user, -1) <= 0 then
  redis.call('HDEL', KEYS[2], user)
  last = 1
end
local since = 0
if last == 1 and redis.call('HEXISTS', KEYS[6], user) == 0 then
  since = tonumber(redis.call('HGET', KEYS[7], user) or '0')
  redis.call('HDEL', KEYS[7], user)
end
if last == 1 and redis.call('EXISTS', KEYS[1]) == 1 then
  redis.call('ZADD', KEYS[4], 'GT', ARGV[3], 'vc:' .. ARGV[1])
end
return {'REMOVED', last, since}
