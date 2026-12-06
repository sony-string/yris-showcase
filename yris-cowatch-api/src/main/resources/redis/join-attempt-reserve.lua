-- 비번방 입장 코드 시도 예약 — 대조 전에 틀린 횟수를 하나 먼저 올린다. 맞으면 호출자가 되돌린다.
--
-- 사용자마다 모든 비번방의 틀린 횟수를 한 키에서 센다. 비회원은 접속 IP 키도 함께 넘겨 두 키를 같은 한도로 센다.
-- 창은 키마다 첫 증가 때 건 TTL이다(고정 창) — Redis 시계가 아니라 키 수명으로 재므로 서버 시계 차이와 무관하다.
-- 키 하나라도 이미 한도에 닿아 있으면 어느 키도 올리지 않고 그 키들 중 가장 긴 남은 창을 돌려준다 — 초과 요청이
-- 값을 부풀려 창을 늘리지 않게, 한쪽만 올라 두 키가 어긋나지 않게.
--
-- KEYS     시도 횟수 키들(사용자 키, 비회원이면 IP 키)
-- ARGV[1] 한도  ARGV[2] 창(ms)
-- 반환 0(예약함) · 남은 창 ms(한도에 닿음, 최소 1)

local limit = tonumber(ARGV[1])
local blocked = 0
for _, key in ipairs(KEYS) do
  local current = tonumber(redis.call('GET', key) or '0')
  if current >= limit then
    local remaining = redis.call('PTTL', key)
    if remaining < 1 then
      remaining = 1
    end
    if remaining > blocked then
      blocked = remaining
    end
  end
end
if blocked > 0 then
  return blocked
end
for _, key in ipairs(KEYS) do
  if redis.call('INCR', key) == 1 then
    redis.call('PEXPIRE', key, ARGV[2])
  end
end
return 0
