-- 동기화 상태 읽기 — 아무것도 쓰지 않는다. 지금(Redis TIME)과 동기화 상태만 돌려준다.
--
-- A 방 상태 hash는 읽지 않는다 — A 키를 읽는 곳은 sync-op 하나다(SD-20).
--
-- KEYS[1] 동기화 상태 hash
-- 반환 {코드, 지금 ms, 상태 HGETALL...}  코드 OK · NO_STATE

local t = redis.call('TIME')
local now = string.format('%.0f', tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000))

local state = redis.call('HGETALL', KEYS[1])
local code = 'OK'
if #state == 0 then
  code = 'NO_STATE'
end

local out = {code, now}
for _, v in ipairs(state) do
  table.insert(out, v)
end
return out
