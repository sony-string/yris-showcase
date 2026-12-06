-- 유휴 티어표 하나를 Redis에서 내린다 — RDS에 다 반영된 것만. 확인과 삭제가 한 스크립트라 그 사이에 이동이 끼지 않는다.
--
-- KEYS[1] 상태 HASH   KEYS[2] dirty SET   KEYS[3] active ZSET
-- ARGV[1] boardId   ARGV[2] RDS의 seq(행이 없으면 빈 값)   ARGV[3] 유휴 기준(epoch ms) — 그 뒤에 움직인 티어표는 내리지 않는다
-- 반환 'unloaded' · 'dirty'(반영 대기) · 'active'(다시 움직임) · 'mismatch'(dirty에 넣음) · 'gone'(상태 없음)

if redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 1 then
  return 'dirty'
end
local score = redis.call('ZSCORE', KEYS[3], ARGV[1])
if score and tonumber(score) > tonumber(ARGV[3]) then
  return 'active'
end
local seq = redis.call('HGET', KEYS[1], 'seq')
if not seq then
  redis.call('ZREM', KEYS[3], ARGV[1])
  return 'gone'
end
if ARGV[2] ~= '' and seq ~= ARGV[2] then
  redis.call('SADD', KEYS[2], ARGV[1])
  return 'mismatch'
end
redis.call('DEL', KEYS[1])
redis.call('ZREM', KEYS[3], ARGV[1])
return 'unloaded'
