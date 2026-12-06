-- 타이머 원소를 새 점수로 옮긴다 — 점수가 읽었을 때 그대로일 때만. 그 사이 다시 걸린 원소를 덮지 않게.
--
-- KEYS[1] timers zset
-- ARGV[1] 원소  ARGV[2] 읽은 점수  ARGV[3] 새 점수
-- 반환 1(옮겼다) · 0

local score = redis.call('ZSCORE', KEYS[1], ARGV[1])
if score and tonumber(score) == tonumber(ARGV[2]) then
  redis.call('ZADD', KEYS[1], ARGV[3], ARGV[1])
  return 1
end
return 0
