-- 위임 보류 — 위임 처리기가 후보 없음을 돌려준 뒤 부른다. 확장으로 연결한 회원이 정말 없을 때만 보류로 바꾼다 — 비회원은
-- 후보가 아니라 비회원 연결만 남았으면 보류다.
--
-- 그 사이 회원이 들어왔으면 유예 원소를 지금으로 다시 넣어 다음 스윕이 처리기를 다시 부르게 한다.
--
-- KEYS[1] 252 방 상태 hash  KEYS[2] users hash  KEYS[3] host-grace hash  KEYS[4] timers zset  KEYS[5] guests set
-- ARGV[1] roomId  ARGV[2] 부재 방장  ARGV[3] 유예 때 방장 버전  ARGV[4] 지금(epoch ms)
-- 반환 ABSENT · STALE · HELD · RETRY

-- 확장으로 연결한 회원 수 — users 필드 중 비회원 표시에 없는 사용자.
local function members_connected(users_key, guests_key)
  if redis.call('SCARD', guests_key) == 0 then
    return redis.call('HLEN', users_key)
  end
  local count = 0
  for _, user in ipairs(redis.call('HKEYS', users_key)) do
    if redis.call('SISMEMBER', guests_key, user) == 0 then
      count = count + 1
    end
  end
  return count
end

if redis.call('EXISTS', KEYS[1]) == 0 then
  return 'ABSENT'
end
local grace = redis.call('HMGET', KEYS[3], 'absentHost', 'hostVersion')
if grace[1] ~= ARGV[2] or grace[2] ~= ARGV[3] then
  return 'STALE'
end
if members_connected(KEYS[2], KEYS[5]) == 0 then
  redis.call('HSET', KEYS[3], 'held', '1')
  redis.call('HDEL', KEYS[3], 'resolveTo')
  redis.call('ZREM', KEYS[4], 'grace:' .. ARGV[1])
  return 'HELD'
end
redis.call('ZADD', KEYS[4], ARGV[4], 'grace:' .. ARGV[1])
return 'RETRY'
