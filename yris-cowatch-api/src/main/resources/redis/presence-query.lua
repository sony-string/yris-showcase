-- 접속 조회 — 방 상태가 없는 방은 빈 집합·0·접속 아님으로 답한다. 쓰지 않는다.
--
-- 「접속」은 확장 연결(users)과 채팅 전용 연결(web-users) 중 어느 쪽이든 연결이 있는 것이다 — 두 필드의 합집합으로 답한다.
--
-- KEYS[1] 252 방 상태 hash  KEYS[2] users hash  KEYS[3] web-users hash
-- ARGV[1] 모드 users(접속 사용자)·count(사용자 수)·user(그 사용자 접속 여부)  ARGV[2] userId(user 모드)
-- 반환 users: {userId…} · count: 수 · user: 1·0

if redis.call('EXISTS', KEYS[1]) == 0 then
  if ARGV[1] == 'users' then
    return {}
  end
  return 0
end
if ARGV[1] == 'user' then
  if redis.call('HEXISTS', KEYS[2], ARGV[2]) == 1 then
    return 1
  end
  return redis.call('HEXISTS', KEYS[3], ARGV[2])
end
local web_only = {}
for _, user in ipairs(redis.call('HKEYS', KEYS[3])) do
  if redis.call('HEXISTS', KEYS[2], user) == 0 then
    table.insert(web_only, user)
  end
end
if ARGV[1] == 'count' then
  return redis.call('HLEN', KEYS[2]) + #web_only
end
local users = redis.call('HKEYS', KEYS[2])
for _, user in ipairs(web_only) do
  table.insert(users, user)
end
return users
