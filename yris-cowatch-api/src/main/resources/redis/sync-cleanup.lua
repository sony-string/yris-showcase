-- 동기화 정리 — 방의 동기화 상태와 그 방 예약 멤버 넷(silence, 배포 전 모양의 resend·autoplay·runtime)을 지운다. 다시 돌려도 결과가 같다.
--
-- KEYS[1] 동기화 상태 hash   KEYS[2] 예약 zset   ARGV[1] roomId
-- 반환 DELETED(상태가 있었다) · ABSENT

local deleted = redis.call('DEL', KEYS[1])
redis.call('ZREM', KEYS[2], ARGV[1] .. ':silence', ARGV[1] .. ':resend', ARGV[1] .. ':autoplay',
  ARGV[1] .. ':runtime')
if deleted > 0 then
  return 'DELETED'
end
return 'ABSENT'
