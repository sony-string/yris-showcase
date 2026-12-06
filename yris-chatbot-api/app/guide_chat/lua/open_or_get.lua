#!lua
-- open_or_get: 쿼터가 없으면 열고, 있으면 그대로 읽는다 (SPEC-FDH-12-chatbot-quota §3.2, ARCH LD-3)
-- 만료는 여는 순간에만 건다 — 있는 키의 만료를 다시 걸지 않는 것이 「질문마다 연장되지 않는다」의 전부다.
-- 생성과 EXPIRE가 한 스크립트라 만료 없는 키가 남지 않는다.
-- KEYS[1] chatbot:quota:{user_uid}
-- ARGV[1] opened_at   ARGV[2] 쿼터 길이(초)
-- 반환 {used, 남은 만료(ms)}
local used = redis.call('HGET', KEYS[1], 'used')
if not used then
  used = '0'
  redis.call('HSET', KEYS[1], 'opened_at', ARGV[1], 'used', used)
  redis.call('EXPIRE', KEYS[1], ARGV[2])
end
return {used, redis.call('PTTL', KEYS[1])}
