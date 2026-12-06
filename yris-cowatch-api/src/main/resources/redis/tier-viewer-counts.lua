-- 티어표 여러 개의 보는 사람 수 — 기준 시간 안에 갱신된 원소만 센다(지우지 않는다).
--
-- KEYS[1..n] 보는 사람 ZSET   ARGV[1] 이보다 오래 갱신되지 않은 원소는 세지 않는다(ms)
-- 반환 키마다 수

local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
local counts = {}
for i = 1, #KEYS do
  counts[i] = redis.call('ZCOUNT', KEYS[i], now - tonumber(ARGV[1]), '+inf')
end
return counts
