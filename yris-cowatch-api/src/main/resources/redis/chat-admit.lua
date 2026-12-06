-- KEYS[1] 멱등 키       cowatch:chat:room:{roomId}:req:{userId}:{requestId}
-- KEYS[2] 수락 기록 키  cowatch:chat:room:{roomId}:flood:{userId}
-- KEYS[3] 설정 키       cowatch:chat:flood-config
-- ARGV[1] 새 messageId · ARGV[2] 멱등 키 TTL(ms, 180000) · ARGV[3]·ARGV[4] 앱 기본값 windowMs·maxCount
-- 반환 {'A', messageId} 수락 · {'D', 처음 발급한 messageId} 중복 · {'R', ''} 도배 거부
local id = redis.call('GET', KEYS[1])
if id then return {'D', id} end
local c = redis.call('HMGET', KEYS[3], 'windowMs', 'maxCount')
local w, m = tonumber(c[1] or ARGV[3]), tonumber(c[2] or ARGV[4])
-- 설정 키 값이 설정 테이블 CHECK 범위 밖이거나 숫자가 아니면(Redis를 손으로 고친 경우) 앱 기본값
if not w or w < 1000 or w > 60000 or w % 1 ~= 0 then w = tonumber(ARGV[3]) end
if not m or m < 1 or m > 100 or m % 1 ~= 0 then m = tonumber(ARGV[4]) end
local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
redis.call('ZREMRANGEBYSCORE', KEYS[2], '-inf', '(' .. (now - w))
if redis.call('ZCARD', KEYS[2]) >= m then return {'R', ''} end
redis.call('ZADD', KEYS[2], now, ARGV[1])
redis.call('PEXPIRE', KEYS[2], w)
redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
return {'A', ARGV[1]}
