-- 비번방 입장 코드 시도 되돌림 — 코드가 맞았을 때 예약으로 올린 횟수를 키마다 하나씩 내린다.
--
-- 키가 있고 값이 0보다 클 때만 내린다. 창이 끝나 키가 사라진 뒤 DECR하면 TTL 없는 −1 키가 생겨 다음 창을 망친다.
-- DECR은 TTL을 그대로 둔다.
--
-- KEYS     예약 때와 같은 시도 횟수 키들
-- 반환 내린 키의 수(0이면 내릴 것 없음)

local released = 0
for _, key in ipairs(KEYS) do
  local current = tonumber(redis.call('GET', key) or '0')
  if current > 0 then
    redis.call('DECR', key)
    released = released + 1
  end
end
return released
