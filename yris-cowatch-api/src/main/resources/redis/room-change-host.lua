-- 방장 교체 — Redis 방장을 RDS가 정한 (방장, 버전)에 맞춘다. Redis는 늘 RDS 방장을 따른다.
--
-- 지금 버전이 입력 이상이면 바꾸지 않고 지금 값을 돌려준다 — 늦게 도착한 옛 교체가 새 방장을 덮지 않게.
--
-- KEYS[1] 방 상태 hash  KEYS[2] 참여자 set  KEYS[3] 강퇴 set
-- ARGV[1] 방장 userId  ARGV[2] 방장 버전
-- 반환 {ABSENT} · {NOT_MEMBER} · {SAME|CHANGED, 지금 방장, 지금 버전}

if redis.call('EXISTS', KEYS[1]) == 0 then
  return {'ABSENT'}
end
if redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 0 or redis.call('SISMEMBER', KEYS[3], ARGV[1]) == 1 then
  return {'NOT_MEMBER'}
end
local current = tonumber(redis.call('HGET', KEYS[1], 'hostVersion'))
if current >= tonumber(ARGV[2]) then
  return {'SAME', redis.call('HGET', KEYS[1], 'hostId'), tostring(current)}
end
redis.call('HSET', KEYS[1], 'hostId', ARGV[1], 'hostVersion', ARGV[2])
return {'CHANGED', ARGV[1], ARGV[2]}
