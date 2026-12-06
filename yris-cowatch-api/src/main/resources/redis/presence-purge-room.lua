-- 방 키 청소 — 끝난 방(방 상태 없음)의 접속 상태 키·타이머 원소·색인을 지운다. 잠금 두 키는 수명으로 사라지게 둔다.
--
-- 방이 다시 열려 있으면(대체 초기화) 아무것도 지우지 않는다. 채팅 전용 키와 그 연결들의 서버별 채팅 전용 색인 원소도 지운다.
--
-- KEYS[1] 252 방 상태 hash  KEYS[2] users  KEYS[3] conns  KEYS[4] host-grace  KEYS[5] published
-- KEYS[6] member-version  KEYS[7] timers zset  KEYS[8] rooms set  KEYS[9] host-stale
-- KEYS[10] web-users  KEYS[11] web-conns  KEYS[12] since  KEYS[13] guests
-- ARGV[1] roomId  ARGV[2] instance 색인 키 접두
-- 반환 PURGED · SKIPPED

if redis.call('EXISTS', KEYS[1]) == 1 then
  return 'SKIPPED'
end
local conns = redis.call('HGETALL', KEYS[3])
for i = 1, #conns, 2 do
  local instance = string.match(conns[i + 1], '|(.*)$')
  redis.call('SREM', ARGV[2] .. instance .. ':conns', ARGV[1] .. '|' .. conns[i])
end
local web_conns = redis.call('HGETALL', KEYS[11])
for i = 1, #web_conns, 2 do
  local instance = string.match(web_conns[i + 1], '|(.*)$')
  redis.call('SREM', ARGV[2] .. instance .. ':web-conns', ARGV[1] .. '|' .. web_conns[i])
end
redis.call('DEL', KEYS[2], KEYS[3], KEYS[4], KEYS[5], KEYS[6], KEYS[9], KEYS[10], KEYS[11], KEYS[12], KEYS[13])
redis.call('ZREM', KEYS[7], 'grace:' .. ARGV[1], 'empty:' .. ARGV[1], 'vc:' .. ARGV[1], 'stale:' .. ARGV[1])
redis.call('SREM', KEYS[8], ARGV[1])
return 'PURGED'
