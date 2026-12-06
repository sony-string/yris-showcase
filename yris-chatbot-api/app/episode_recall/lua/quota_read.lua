#!lua flags=no-writes
-- quota_read: 한도 창 읽기 (SPEC §5.2). 쓰기 없음 — `no-writes`라 메모리 가득이어도 읽힌다.
-- KEYS[1] recall:quota:{uid}
-- 반환 {used, windowStart} — 창이 없으면 둘 다 nil
return redis.call('HMGET', KEYS[1], 'used', 'windowStart')
