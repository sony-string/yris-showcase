-- 잠금을 실시간 상태에 쓴다 — 내려가 있으면 쓰지 않는다(빈 상태가 생기면 올리기가 건너뛴다). 다음에 올릴 때 RDS 값을 읽는다.
--
-- KEYS[1] 상태 HASH
-- ARGV[1] 잠그면 '1', 풀면 '0'
-- 반환 1 썼음 · 0 내려가 있음

if redis.call('EXISTS', KEYS[1]) == 0 then
  return 0
end
redis.call('HSET', KEYS[1], 'locked', ARGV[1])
return 1
