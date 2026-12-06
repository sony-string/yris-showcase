#!lua
-- charge: 쿼터가 있을 때만 `used`에 더한다 (SPEC-FDH-12-chatbot-quota §3.2)
-- 그냥 HINCRBY면 턴 도중 만료된 쿼터를 만료 없는 키로 되살린다. 만료는 건드리지 않는다.
-- KEYS[1] chatbot:quota:{user_uid}
-- ARGV[1] 더할 양(0 이상의 정수)
-- 반환 {used, 남은 만료(ms)} — 쿼터가 없으면 nil
if not redis.call('HGET', KEYS[1], 'used') then
  return false
end
return {redis.call('HINCRBY', KEYS[1], 'used', ARGV[1]), redis.call('PTTL', KEYS[1])}
