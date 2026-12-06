-- 동기화 예약 미루기 — 원소의 점수가 읽은 값 그대로일 때만 지금(Redis TIME) + 지연으로 옮긴다.
--
-- KEYS[1] 예약 zset   ARGV[1] 멤버   ARGV[2] 읽은 점수   ARGV[3] 지연 ms
-- 반환 1(옮김) · 0(없거나 점수가 바뀜)

local score = redis.call('ZSCORE', KEYS[1], ARGV[1])
if not score or tonumber(score) ~= tonumber(ARGV[2]) then
  return 0
end
local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
redis.call('ZADD', KEYS[1], 'XX', string.format('%.0f', now + tonumber(ARGV[3])), ARGV[1])
return 1
