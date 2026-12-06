-- 강퇴 판정 — 대상을 참여자 set·입장 순서에서 빼고 강퇴 set에 넣는다. 한 스크립트라 입장·종료와 겹쳐도 순서대로 판정된다.
--
-- 권한을 대상 상태보다 먼저 본다 — 비방장이 누가 강퇴됐는지 떠볼 수 없게. 한 방·한 사용자는 참여자 set과 강퇴 set에
-- 동시에 있을 수 없다: 강퇴는 세 키를 한 번에 옮기고, 입장 스크립트도 강퇴 set을 참여자 set보다 먼저 본다.
-- 방장 버전·로비 요약·필터 집합·작품 집계는 건드리지 않는다(시청자 수는 실시간 접속이 접속 기준으로 고친다).
--
-- KEYS[1] 방 상태 hash  KEYS[2] 참여자 set  KEYS[3] 강퇴 set  KEYS[4] 입장 순서 zset
-- ARGV[1] 요청자 userId  ARGV[2] 대상 userId
-- 반환 MISSING(방 상태 없음) · NOT_HOST · SELF · ALREADY_KICKED · NOT_MEMBER · KICKED

if redis.call('EXISTS', KEYS[1]) == 0 then
  return 'MISSING'
end
local host = redis.call('HGET', KEYS[1], 'hostId')
if ARGV[1] ~= host then
  return 'NOT_HOST'
end
if ARGV[2] == host then
  return 'SELF'
end
if redis.call('SISMEMBER', KEYS[3], ARGV[2]) == 1 then
  return 'ALREADY_KICKED'
end
if redis.call('SISMEMBER', KEYS[2], ARGV[2]) == 0 then
  return 'NOT_MEMBER'
end
redis.call('SREM', KEYS[2], ARGV[2])
redis.call('ZREM', KEYS[4], ARGV[2])
redis.call('SADD', KEYS[3], ARGV[2])
return 'KICKED'
