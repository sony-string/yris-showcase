-- 시청자 수 잠금 — 잡으면 먼저 풀지 않는다(방당 2초에 한 번). 못 잡으면 확인 발행을 잠금이 풀릴 때로 미룬다.
--
-- KEYS[1] viewer-count-lock  KEYS[2] timers zset
-- ARGV[1] roomId  ARGV[2] instanceId  ARGV[3] 지금(epoch ms)  ARGV[4] 잠금 수명(ms)
-- 반환 ACQUIRED · BUSY

if redis.call('SET', KEYS[1], ARGV[2], 'NX', 'PX', ARGV[4]) then
  return 'ACQUIRED'
end
local ttl = redis.call('PTTL', KEYS[1])
if ttl < 0 then
  ttl = 0
end
redis.call('ZADD', KEYS[2], 'GT', string.format('%.0f', tonumber(ARGV[3]) + ttl), 'vc:' .. ARGV[1])
return 'BUSY'
