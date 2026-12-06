-- 티어표 실시간 상태를 RDS 값으로 올린다 — 이미 있으면 건드리지 않는다(동시에 올려도 하나만 남는다).
-- 이동 없이 올라간 티어표도 정리 대상이 되도록 active에 올린 시각을 넣는다. 상태 키에는 TTL이 없다.
--
-- KEYS[1] 상태 HASH   KEYS[2] active ZSET
-- ARGV[1] boardId   ARGV[2] 새 epoch   ARGV[3] seq(RDS에 반영된 값)   ARGV[4] at(마지막 이동 epoch ms)
-- ARGV[5..] 필드·값 쌍 — i:{itemId}, {줄}|{정렬 키}|{seq} · 잠긴 티어표면 locked, 1
-- 반환 {1, epoch, seq} 새로 올림 · {0, epoch, seq} 이미 있음

if redis.call('EXISTS', KEYS[1]) == 1 then
  local v = redis.call('HMGET', KEYS[1], 'epoch', 'seq')
  return {0, v[1] or '', v[2] or '0'}
end
redis.call('HSET', KEYS[1], 'seq', ARGV[3], 'epoch', ARGV[2], 'at', ARGV[4])
for i = 5, #ARGV, 2 do
  redis.call('HSET', KEYS[1], ARGV[i], ARGV[i + 1])
end
local t = redis.call('TIME')
redis.call('ZADD', KEYS[2], tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000), ARGV[1])
return {1, ARGV[2], ARGV[3]}
