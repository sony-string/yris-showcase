-- 방 종료 — 방 키 넷을 지우고, 필터 집합 여덟 개와 로비 요약에서 방을 뺀다. 다시 돌려도 결과가 같다.
--
-- 작품 집계는 요약을 실제로 지운 호출에서만 내린다 — 재실행이 집계를 두 번 내리지 않게. 방 수가 0이 되면
-- 두 집계 hash에서 그 작품을 지운다.
--
-- KEYS[1] 방 상태 hash  KEYS[2] 참여자 set  KEYS[3] 강퇴 set  KEYS[4] 입장 순서 zset
-- KEYS[5] 로비 요약 hash  KEYS[6] 작품 집계(방 수)  KEYS[7] 작품 집계(작품 JSON)
-- KEYS[8..15] 필터 집합 여덟 개
-- ARGV[1] roomId  ARGV[2] cowatchTitleId
-- 반환 DELETED(방 키가 있었다) · ABSENT

local deleted = redis.call('DEL', KEYS[1], KEYS[2], KEYS[3], KEYS[4])
for i = 8, 15 do
  redis.call('ZREM', KEYS[i], ARGV[1])
end
if redis.call('HDEL', KEYS[5], ARGV[1]) == 1 then
  local remaining = redis.call('HINCRBY', KEYS[6], ARGV[2], -1)
  if remaining <= 0 then
    redis.call('HDEL', KEYS[6], ARGV[2])
    redis.call('HDEL', KEYS[7], ARGV[2])
  end
end
if deleted > 0 then
  return 'DELETED'
end
return 'ABSENT'
