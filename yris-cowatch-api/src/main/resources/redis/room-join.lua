-- 입장 판정 — 방 상태·강퇴 여부를 보고 참여를 넣는다. 한 스크립트라 강퇴·종료와 겹쳐도 순서대로 판정된다.
--
-- 한 방·한 사용자는 참여자 set과 강퇴 set에 동시에 있을 수 없다. 강퇴 set을 먼저 보므로 강퇴자는 참여자로
-- 들어가지 못한다. 재입장은 첫 입장 시각을 덮지 않는다(ZADD NX).
--
-- 「새 참여 허용」이 0이면 참여자만 통과시키고 비참여자는 아무것도 쓰지 않고 CODE_REQUIRED를 돌려준다 — 비번방에서
-- 코드 검증 없이 비참여자가 참여자 set에 들어가는 일이 이 원자성으로 없다. 공개 여부는 보지 않는다: 호출자가 공개방·
-- 코드 대조 성공에 1, 비번방의 코드 없는 입장에 0을 넘긴다.
--
-- KEYS[1] 방 상태 hash  KEYS[2] 참여자 set  KEYS[3] 강퇴 set  KEYS[4] 입장 순서 zset
-- ARGV[1] userId  ARGV[2] 지금(epoch ms)  ARGV[3] 새 참여 허용(1·0)
-- 반환 MISSING(방 상태 없음) · KICKED · EXISTING · CODE_REQUIRED · NEW

if redis.call('EXISTS', KEYS[1]) == 0 then
  return 'MISSING'
end
if redis.call('SISMEMBER', KEYS[3], ARGV[1]) == 1 then
  return 'KICKED'
end
if redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 1 then
  return 'EXISTING'
end
if ARGV[3] ~= '1' then
  return 'CODE_REQUIRED'
end
redis.call('SADD', KEYS[2], ARGV[1])
redis.call('ZADD', KEYS[4], 'NX', ARGV[2], ARGV[1])
return 'NEW'
