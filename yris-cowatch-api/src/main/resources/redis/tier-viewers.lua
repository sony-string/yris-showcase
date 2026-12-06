-- 보는 사람 갱신 — 이 서버의 세션을 지금 시각으로 넣고, 떠난 세션을 빼고, 오래된 원소를 지운 뒤 센다.
-- 보는 사람 키는 버려도 되는 값이라 갱신마다 TTL을 다시 건다(아무도 갱신하지 않으면 사라진다).
--
-- KEYS[1] 보는 사람 ZSET(원소 = {서버 이름}:{세션 ID}, 점수 = 마지막 확인 epoch ms)
-- ARGV[1] 이보다 오래 갱신되지 않은 원소를 지운다(ms)   ARGV[2] TTL(ms)   ARGV[3] 넣을 원소 수 n
-- ARGV[4..3+n] 넣을 원소   ARGV[4+n..] 뺄 원소
-- 반환 갱신 뒤 원소 수

local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
local n = tonumber(ARGV[3])
for i = 4, 3 + n do
  redis.call('ZADD', KEYS[1], now, ARGV[i])
end
for i = 4 + n, #ARGV do
  redis.call('ZREM', KEYS[1], ARGV[i])
end
redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', '(' .. (now - tonumber(ARGV[1])))
local count = redis.call('ZCARD', KEYS[1])
if count > 0 then
  redis.call('PEXPIRE', KEYS[1], ARGV[2])
end
return count
