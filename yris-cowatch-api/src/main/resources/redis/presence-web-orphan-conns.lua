-- 주인 없는 채팅 전용 쌍 정리 — 그 방 web-conns 중 instanceId에 생존 점수가 없는 쌍만 채팅 전용 연결 제거 규칙으로 지운다.
--
-- 점수가 있으면 오래됐어도 건드리지 않는다(주인 없는 쌍 정리와 같다). 죽은 서버 정리·종료 정리는 확장 연결만 치우고 끝에
-- 그 서버의 생존 점수를 지우므로, 남은 채팅 전용 쌍을 여기서 거둔다. 사용자의 마지막 채팅 전용 연결이 빠졌으면 확인
-- 발행을 예약한다. 서버 색인 키 이름은 접두 인자로 이 안에서 만든다(운영 Redis는 단일 노드다).
--
-- KEYS[1] 252 방 상태 hash  KEYS[2] web-users hash  KEYS[3] web-conns hash  KEYS[4] timers zset
-- KEYS[5] instances zset
-- ARGV[1] roomId  ARGV[2] 예약 시각  ARGV[3] instance 색인 키 접두
-- 반환 {결과 CLEANED·ABSENT, 지운 쌍 수}

if redis.call('EXISTS', KEYS[1]) == 0 then
  return {'ABSENT', 0}
end
local conns = redis.call('HGETALL', KEYS[3])
local removed = 0
local reserve = false
for i = 1, #conns, 2 do
  local conn = conns[i]
  local user, instance = string.match(conns[i + 1], '^([^|]*)|(.*)$')
  if not redis.call('ZSCORE', KEYS[5], instance) then
    redis.call('HDEL', KEYS[3], conn)
    redis.call('SREM', ARGV[3] .. instance .. ':web-conns', ARGV[1] .. '|' .. conn)
    removed = removed + 1
    if redis.call('HINCRBY', KEYS[2], user, -1) <= 0 then
      redis.call('HDEL', KEYS[2], user)
      reserve = true
    end
  end
end
if reserve then
  redis.call('ZADD', KEYS[4], 'GT', ARGV[2], 'vc:' .. ARGV[1])
end
return {'CLEANED', removed}
