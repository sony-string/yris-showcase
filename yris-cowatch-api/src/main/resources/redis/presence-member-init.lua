-- 새 방의 목록 버전 — 버전 0과 방장 버전을 없을 때만 적는다(같은 사건을 다시 받아도 결과가 같다).
--
-- KEYS[1] 252 방 상태 hash  KEYS[2] member-version hash  KEYS[3] rooms set
-- ARGV[1] roomId  ARGV[2] 사건의 방장 버전
-- 반환 1(적었다) · 0(방 상태 없음)

if redis.call('EXISTS', KEYS[1]) == 0 then
  return 0
end
redis.call('HSETNX', KEYS[2], 'version', '0')
redis.call('HSETNX', KEYS[2], 'hostVersion', ARGV[2])
redis.call('SADD', KEYS[3], ARGV[1])
return 1
