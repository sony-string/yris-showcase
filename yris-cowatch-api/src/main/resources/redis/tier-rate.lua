-- 토큰 버킷 — 키마다 남은 토큰을 다시 채워 보고, 모두 하나 이상 남았을 때만 하나씩 쓴다(하나라도 비면 아무것도 쓰지 않는다).
-- 시각은 서버마다 다른 앱 시계가 아니라 Redis TIME이다. 버킷은 버려도 되는 값이라 다 차는 시간만큼 TTL을 건다.
--
-- KEYS[n] 버킷 HASH(t = 남은 토큰, ts = 마지막 계산 epoch ms)
-- ARGV[3n-2] burst · ARGV[3n-1] refill · ARGV[3n] per(ms) — per 동안 refill개가 다시 찬다, 최대 burst개
-- 반환 1(통과) · 0(거절)

local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
local left = {}
for i = 1, #KEYS do
  local burst = tonumber(ARGV[3 * i - 2])
  local refill = tonumber(ARGV[3 * i - 1])
  local per = tonumber(ARGV[3 * i])
  local b = redis.call('HMGET', KEYS[i], 't', 'ts')
  local tokens, ts = tonumber(b[1]), tonumber(b[2])
  if not tokens or not ts then
    tokens, ts = burst, now
  end
  tokens = math.min(burst, tokens + math.max(0, now - ts) * refill / per)
  if tokens < 1 then
    return 0
  end
  left[i] = tokens
end
for i = 1, #KEYS do
  local burst = tonumber(ARGV[3 * i - 2])
  local refill = tonumber(ARGV[3 * i - 1])
  local per = tonumber(ARGV[3 * i])
  redis.call('HSET', KEYS[i], 't', left[i] - 1, 'ts', now)
  redis.call('PEXPIRE', KEYS[i], math.ceil(burst * per / refill))
end
return 1
