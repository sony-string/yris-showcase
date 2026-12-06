-- 때가 된 침묵 예약 — 점수(마감 시각 ms)가 지금(Redis TIME) 이하인 원소를 점수 순으로 최대 개수만큼. 침묵 원소는 꺼내기만 하고 지우지 않는다.
--
-- 처리는 sync-op가 읽은 점수와 지금 점수가 같을 때만 한다 — 같은 원소를 여러 서버가 읽어도 한 서버만 바꾼다.
-- 꺼낸 것 가운데 침묵이 아닌 옛 멤버(:resend·:autoplay·:runtime, 배포 전 모양)는 여기서 지우고 돌려주지 않는다(LD-15).
-- 배포 전 방은 침묵 예약이 없을 수 있다 — 옛 멤버를 지울 때 그 방 침묵 예약이 없으면 지금 + 다시 잡는 간격으로 넣어(NX),
-- 끝난 방의 동기화 키 정리를 맡길 예약이 0개가 되지 않게 한다.
--
-- KEYS[1] 예약 zset   ARGV[1] 개수   ARGV[2] 다시 잡는 간격 ms
-- 반환 {지금 ms, 지운 옛 멤버 수, 멤버1, 점수1, 멤버2, 점수2, ...}

local SUFFIX = ':silence'

local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
local recheck_ms = tonumber(ARGV[2])

local function fmt(n)
  return string.format('%.0f', n)
end

local due = redis.call('ZRANGEBYSCORE', KEYS[1], '-inf', fmt(now), 'WITHSCORES', 'LIMIT', 0,
  tonumber(ARGV[1]))
local out = {fmt(now), '0'}
local removed = 0
for i = 1, #due, 2 do
  local member = due[i]
  if string.sub(member, -#SUFFIX) == SUFFIX then
    table.insert(out, member)
    table.insert(out, due[i + 1])
  else
    redis.call('ZREM', KEYS[1], member)
    removed = removed + 1
    local room_id = string.match(member, '^(.+):[^:]+$')
    if room_id then
      redis.call('ZADD', KEYS[1], 'NX', fmt(now + recheck_ms), room_id .. SUFFIX)
    end
  end
end
out[2] = tostring(removed)
return out
