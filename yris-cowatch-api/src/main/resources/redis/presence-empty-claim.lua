-- 빈 방 원소 판정 — 스윕이 방 처리 잠금을 잡은 뒤 부른다. PROCEED일 때만 빈 방 처리기를 부른다.
--
-- 확장으로 연결한 회원이 있으면 낡은 원소다 — 비회원 연결만 남은 방은 빈 방으로 끝낸다.
--
-- KEYS[1] 252 방 상태 hash  KEYS[2] users hash  KEYS[3] timers zset  KEYS[4] guests set
-- ARGV[1] roomId  ARGV[2] 지금(epoch ms)
-- 반환 {GONE} · {NOT_DUE} · {ROOM_ABSENT}(원소 셋 삭제) · {STALE}(원소 삭제) · {PROCEED, 읽은 점수, 남은 비회원 수}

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

local member = 'empty:' .. ARGV[1]
local score = redis.call('ZSCORE', KEYS[3], member)
if not score then
  return {'GONE'}
end
if tonumber(score) > tonumber(ARGV[2]) then
  return {'NOT_DUE'}
end
if redis.call('EXISTS', KEYS[1]) == 0 then
  redis.call('ZREM', KEYS[3], 'grace:' .. ARGV[1], member, 'vc:' .. ARGV[1])
  return {'ROOM_ABSENT'}
end
local members = members_connected(KEYS[2], KEYS[4])
if members > 0 then
  redis.call('ZREM', KEYS[3], member)
  return {'STALE'}
end
return {'PROCEED', score, redis.call('HLEN', KEYS[2]) - members}
