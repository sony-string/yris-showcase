-- 토큰 버킷 한 번 소비 — 충전·차감·다음 토큰까지 남은 시간을 한 번에 계산한다.
--
-- 원자성이 요점이다. 읽고 쓰는 것을 애플리케이션에서 나눠 하면 두 요청이 같은 잔량을 읽어
-- 한도를 넘겨 통과한다.
--
-- 시각은 Redis 의 TIME 을 쓴다 — 태스크마다 시계가 조금씩 어긋나면 충전량이 태스크별로 달라진다.
--
-- KEYS[1]  버킷 키
-- ARGV[1]  버킷 용량(버스트)
-- ARGV[2]  충전 주기마다 채우는 토큰 수
-- ARGV[3]  충전 주기(밀리초)
-- ARGV[4]  키 수명(밀리초)
-- 반환      { 통과 여부(1/0), 다음 토큰까지 남은 밀리초 }

local key = KEYS[1]
local burst = tonumber(ARGV[1])
local refill_tokens = tonumber(ARGV[2])
local refill_period = tonumber(ARGV[3])
local ttl = tonumber(ARGV[4])

local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)

local bucket = redis.call('HMGET', key, 'tokens', 'ts')
local tokens = tonumber(bucket[1])
local ts = tonumber(bucket[2])
if tokens == nil or ts == nil then
    tokens = burst
    ts = now
end

-- 지난 시간만큼 채운다. 시계가 뒤로 간 경우(음수)는 0 으로 접어 충전을 건너뛴다.
local elapsed = now - ts
if elapsed < 0 then
    elapsed = 0
end
tokens = math.min(burst, tokens + (elapsed / refill_period) * refill_tokens)

local allowed = 0
local retry_after = 0
if tokens >= 1 then
    tokens = tokens - 1
    allowed = 1
else
    retry_after = math.ceil((1 - tokens) * refill_period / refill_tokens)
end

redis.call('HSET', key, 'tokens', tokens, 'ts', now)
redis.call('PEXPIRE', key, ttl)

return { allowed, retry_after }
