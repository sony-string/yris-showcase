-- 유예 원소 판정 — 스윕이 방 처리 잠금을 잡은 뒤 부른다. PROCEED일 때만 위임 처리기를 부른다.
--
-- 방이 끝났으면 원소 셋과 유예 기록을, 유예 기록의 (부재 방장, 버전)이 지금 방장과 다르면 기록과 원소를, 부재 방장이
-- 돌아왔으면 기록과 원소를 지운다. 빈 방 마감도 지났으면 빈 방이 이기도록 아무것도 하지 않는다.
--
-- KEYS[1] 252 방 상태 hash  KEYS[2] users hash  KEYS[3] host-grace hash  KEYS[4] timers zset
-- KEYS[5] host-stale hash
-- ARGV[1] roomId  ARGV[2] 지금(epoch ms)
-- 반환 {GONE} · {NOT_DUE} · {ROOM_ABSENT, 원인} · {STALE} · {STALE_HOST} · {HOST_BACK, 원인} · {EMPTY_FIRST, 읽은 점수, 원인}
--      · {PROCEED, 부재 방장, 유예 때 방장 버전, 해소 대상(없으면 ''), 읽은 점수, 원인}
--      원인은 유예 기록의 cause — 방을 만들 때 건 유예면 created, 그 밖은 

-- 지금 방장 버전보다 뒤처진 유예를 지우거나 덮기 전에 방 단위 복구 표시(유예 버전 → 부재 방장)와 복구 원소를 남긴다 —
-- 그 유예의 위임이 반영됐는데 교체 뒤 처리가 빠졌을 수 있어, 스윕이 방 처리 잠금 아래에서 빠진 기록·방송을 잇는다.
local function mark_stale(grace_key, stale_key, timers_key, room, current_version, due)
  local grace = redis.call('HMGET', grace_key, 'absentHost', 'hostVersion')
  if grace[1] and grace[2] and current_version and tonumber(current_version) > tonumber(grace[2]) then
    redis.call('HSET', stale_key, grace[2], grace[1])
    redis.call('ZADD', timers_key, 'LT', due, 'stale:' .. room)
  end
end

local member = 'grace:' .. ARGV[1]
local score = redis.call('ZSCORE', KEYS[4], member)
if not score then
  return {'GONE'}
end
if tonumber(score) > tonumber(ARGV[2]) then
  return {'NOT_DUE'}
end
local grace = redis.call('HMGET', KEYS[3], 'absentHost', 'hostVersion', 'resolveTo', 'cause')
local cause = grace[4] or ''
if redis.call('EXISTS', KEYS[1]) == 0 then
  redis.call('DEL', KEYS[3])
  redis.call('ZREM', KEYS[4], member, 'empty:' .. ARGV[1], 'vc:' .. ARGV[1])
  return {'ROOM_ABSENT', cause}
end

if not grace[1] then
  redis.call('ZREM', KEYS[4], member)
  return {'STALE'}
end
local host = redis.call('HMGET', KEYS[1], 'hostId', 'hostVersion')
if grace[1] ~= host[1] or grace[2] ~= host[2] then
  mark_stale(KEYS[3], KEYS[5], KEYS[4], ARGV[1], host[2], ARGV[2])
  redis.call('DEL', KEYS[3])
  redis.call('ZREM', KEYS[4], member)
  return {'STALE_HOST'}
end
if tonumber(redis.call('HGET', KEYS[2], grace[1]) or '0') > 0 then
  redis.call('DEL', KEYS[3])
  redis.call('ZREM', KEYS[4], member)
  return {'HOST_BACK', cause}
end
local empty = redis.call('ZSCORE', KEYS[4], 'empty:' .. ARGV[1])
if empty and tonumber(empty) <= tonumber(ARGV[2]) then
  return {'EMPTY_FIRST', score, cause}
end
return {'PROCEED', grace[1], grace[2], grace[3] or '', score, cause}
