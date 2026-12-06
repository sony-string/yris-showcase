-- 채팅 전용 연결 추가 — (연결, 방) 쌍 하나를 채팅 전용 집계에 더한다. 같은 쌍을 다시 넣으면 아무것도 바꾸지 않는다.
--
-- 확장 연결 집계(users·conns)와 유예 기록·빈 방·유예 원소는 건드리지 않는다 — 방장 후보·방장 부재·빈 방 판정은 확장
-- 연결만 센다. 사용자의 첫 채팅 전용 연결이면 확인 발행을 예약한다(낼지는 참여자 변화분이 두 집계의 합집합으로 가린다).
-- 사용자의 첫 채팅 전용 연결이고 확장 연결도 없으면(그 방 연결 0 → 1) 첫 연결 시각을 덮어쓴다(FDH-352 체류시간).
--
-- KEYS[1] 252 방 상태 hash  KEYS[2] web-users hash  KEYS[3] web-conns hash  KEYS[4] timers zset
-- KEYS[5] rooms set           KEYS[6] 이 서버 채팅 전용 색인 set  KEYS[7] users hash  KEYS[8] since hash
-- ARGV[1] roomId  ARGV[2] connectionId  ARGV[3] userId  ARGV[4] instanceId  ARGV[5] 예약 시각(지금 + 예약 지연)
-- ARGV[6] 지금(epoch ms)
-- 반환 {결과 ADDED·EXISTS·ROOM_ABSENT, 사용자 첫 연결 0·1}

if redis.call('EXISTS', KEYS[1]) == 0 then
  return {'ROOM_ABSENT', 0}
end
if redis.call('HEXISTS', KEYS[3], ARGV[2]) == 1 then
  return {'EXISTS', 0}
end

redis.call('HSET', KEYS[3], ARGV[2], ARGV[3] .. '|' .. ARGV[4])
local count = redis.call('HINCRBY', KEYS[2], ARGV[3], 1)
redis.call('SADD', KEYS[6], ARGV[1] .. '|' .. ARGV[2])
redis.call('SADD', KEYS[5], ARGV[1])
if count == 1 then
  redis.call('ZADD', KEYS[4], 'GT', ARGV[5], 'vc:' .. ARGV[1])
  if redis.call('HEXISTS', KEYS[7], ARGV[3]) == 0 then
    redis.call('HSET', KEYS[8], ARGV[3], ARGV[6])
  end
end
return {'ADDED', count == 1 and 1 or 0}
