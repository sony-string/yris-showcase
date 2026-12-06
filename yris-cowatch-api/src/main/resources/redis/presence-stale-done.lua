-- 복구 완료 — 위임 처리기가 복구 표시를 처리한 뒤 스윕이 같은 잠금 안에서 부른다.
--
-- 넘겨받은 표시 중 값이 그대로인 것만 다룬다. 다음 방장을 푼 표시는 지운다. 풀지 못한 표시(유예 버전 v)는 다음 방장을 알려 줄
-- 단서 — 버전 v + 1의 표시, 또는 그 표시가 될 버전 v + 1의 유예 — 가 있으면 남기고, 없으면 지운다: 방장 버전은 오르기만 해서
-- 그 뒤로는 단서가 생길 수 없다. 표시가 더 없으면 복구 원소를 지운다. 넘겨받지 않은 새 표시가 있으면 원소를 그대로 두어 다음
-- 스윕이 곧 처리하게 하고, 단서를 기다리는 표시만 남았으면 원소를 다음 시도 시각으로 옮긴다 — 단서가 표시로 바뀌면 그 스크립트가
-- 원소를 다시 당긴다.
--
-- KEYS[1] host-stale hash  KEYS[2] timers zset  KEYS[3] host-grace hash
-- ARGV[1] roomId  ARGV[2] 다음 시도 시각(epoch ms)
-- ARGV[3] 유예 버전 1  ARGV[4] 부재 방장 1  ARGV[5] 풂 1·0  ARGV[6] 유예 버전 2  …
-- 반환 남은 표시 수

local handed = {}
for i = 3, #ARGV, 3 do
  handed[ARGV[i]] = ARGV[i + 1]
  if ARGV[i + 2] == '1' and redis.call('HGET', KEYS[1], ARGV[i]) == ARGV[i + 1] then
    redis.call('HDEL', KEYS[1], ARGV[i])
  end
end
local grace_version = redis.call('HGET', KEYS[3], 'hostVersion')
for i = 3, #ARGV, 3 do
  if ARGV[i + 2] == '0' and redis.call('HGET', KEYS[1], ARGV[i]) == ARGV[i + 1] then
    local following = tostring(tonumber(ARGV[i]) + 1)
    if redis.call('HEXISTS', KEYS[1], following) == 0 and grace_version ~= following then
      redis.call('HDEL', KEYS[1], ARGV[i])
    end
  end
end

local member = 'stale:' .. ARGV[1]
local left = redis.call('HGETALL', KEYS[1])
if #left == 0 then
  redis.call('ZREM', KEYS[2], member)
  return 0
end
for i = 1, #left, 2 do
  if handed[left[i]] ~= left[i + 1] then
    return #left / 2
  end
end
redis.call('ZADD', KEYS[2], ARGV[2], member)
return #left / 2
