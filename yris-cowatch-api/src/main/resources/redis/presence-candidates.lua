-- 후보 읽기 — 위임 처리기가 부른다. 쓰지 않는다.
--
-- 입장 순서(252)를 점수 오름차순 100개씩 끝까지 읽어, 접속 중이고 부재 방장·해소 대상이 아닌 회원을 모두 담는다. 한도를 두지
-- 않는다 — 처리기가 다른 열린 방의 방장을 RDS로 가려 맨 뒤로 미루므로, 앞쪽 몇 명이 그런 사람이어도 뒤의 다른 후보를 놓치지
-- 않게. 해소 대상은 입장 순서에 있고 접속 중일 때만 접속으로 본다 — 강퇴된 해소 대상은 입장 순서에서 빠져 있다.
-- 비회원(비회원 표시에 있는 사용자)은 방장이 되지 않아 후보에도, 해소 대상 접속에도 넣지 않는다.
--
-- KEYS[1] 252 방 상태 hash  KEYS[2] users hash  KEYS[3] 252 입장 순서 zset  KEYS[4] guests set
-- ARGV[1] 부재 방장  ARGV[2] 해소 대상(없으면 '')
-- 반환 {결과 OK·ROOM_ABSENT, 부재 방장 연결 수, 해소 대상 접속 0·1, {userId, 점수, userId, 점수, …}}

if redis.call('EXISTS', KEYS[1]) == 0 then
  return {'ROOM_ABSENT', 0, 0, {}}
end
local absent_connections = tonumber(redis.call('HGET', KEYS[2], ARGV[1]) or '0')
local resolve_connected = 0
if ARGV[2] ~= '' and redis.call('ZSCORE', KEYS[3], ARGV[2])
    and tonumber(redis.call('HGET', KEYS[2], ARGV[2]) or '0') > 0
    and redis.call('SISMEMBER', KEYS[4], ARGV[2]) == 0 then
  resolve_connected = 1
end

local picked = {}
local start = 0
while true do
  local page = redis.call('ZRANGE', KEYS[3], start, start + 99, 'WITHSCORES')
  if #page == 0 then
    break
  end
  for i = 1, #page, 2 do
    local user = page[i]
    if user ~= ARGV[1] and user ~= ARGV[2]
        and tonumber(redis.call('HGET', KEYS[2], user) or '0') > 0
        and redis.call('SISMEMBER', KEYS[4], user) == 0 then
      table.insert(picked, user)
      table.insert(picked, page[i + 1])
    end
  end
  start = start + 100
end
return {'OK', absent_connections, resolve_connected, picked}
