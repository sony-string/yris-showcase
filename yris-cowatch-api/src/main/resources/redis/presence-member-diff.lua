-- 참여자 변화분 — 시청자 수 잠금을 잡은 서버가 부른다. 들어온·나간 사람과 방장 변화가 있을 때만 목록 버전을 올린다.
--
-- 지금 접속한 사용자 = 확장 연결(users)과 채팅 전용 연결(web-users) 필드의 합집합(중복 없이). joined = 지금 접속한
-- 사용자 − 마지막으로 발행한 집합, left = 그 반대. 방장 변화 = 지금 방장 버전이 마지막으로 반영한 버전과 다름. 마감 변화 =
-- 지금 빈 방 원소의 마감(없으면 '')이 마지막으로 반영한 마감과 다름 — 빈 방 원소가 걸리거나 풀린 것도 목록 버전을 올려
-- 곧 끝남을 알린다. 버전 필드가 없으면(저장소가 비었다) 발행 집합을 빈 것으로 보고 버전을 지금 시각에서 시작한다 — 옛
-- 버전보다 늘 커서 같은 번호가 다른 집합을 가리키지 않는다. 바꾸면 2초 뒤 확인 발행을 건다.
--
-- KEYS[1] 252 방 상태 hash  KEYS[2] users hash  KEYS[3] published set  KEYS[4] member-version hash
-- KEYS[5] timers zset        KEYS[6] web-users hash
-- ARGV[1] roomId  ARGV[2] 지금(epoch ms)  ARGV[3] 다음 확인 시각(지금 + 2초)
-- 반환 {결과 ABSENT·UNCHANGED·CHANGED, 버전, 접속 사용자 수(합집합 크기), 지금 방장, 방장 버전, {joined…}, {left…},
--       빈 방 마감 epoch ms(없으면 '')}

if redis.call('EXISTS', KEYS[1]) == 0 then
  return {'ABSENT', 0, 0, '', 0, {}, {}, ''}
end
local current = redis.call('HKEYS', KEYS[2])
local connected = {}
for _, user in ipairs(current) do
  connected[user] = true
end
for _, user in ipairs(redis.call('HKEYS', KEYS[6])) do
  if not connected[user] then
    connected[user] = true
    table.insert(current, user)
  end
end
local has_version = redis.call('HEXISTS', KEYS[4], 'version') == 1
local published = {}
if has_version then
  for _, user in ipairs(redis.call('SMEMBERS', KEYS[3])) do
    published[user] = true
  end
end
local joined = {}
for _, user in ipairs(current) do
  if not published[user] then
    table.insert(joined, user)
  end
end
local left = {}
for user in pairs(published) do
  if not connected[user] then
    table.insert(left, user)
  end
end

local host = redis.call('HMGET', KEYS[1], 'hostId', 'hostVersion')
local seen = redis.call('HMGET', KEYS[4], 'hostVersion', 'closingAt')
local host_changed = seen[1] ~= host[2]
local closing = redis.call('ZSCORE', KEYS[5], 'empty:' .. ARGV[1]) or ''
if closing ~= '' then
  closing = string.format('%.0f', tonumber(closing))
end
local closing_changed = (seen[2] or '') ~= closing
if #joined == 0 and #left == 0 and not host_changed and not closing_changed then
  local version = redis.call('HGET', KEYS[4], 'version') or '0'
  return {'UNCHANGED', tonumber(version), #current, host[1], tonumber(host[2]), {}, {}, closing}
end

redis.call('DEL', KEYS[3])
for i = 1, #current, 1000 do
  redis.call('SADD', KEYS[3], unpack(current, i, math.min(i + 999, #current)))
end
local version
if has_version then
  version = redis.call('HINCRBY', KEYS[4], 'version', 1)
else
  redis.call('HSET', KEYS[4], 'version', ARGV[2])
  version = tonumber(ARGV[2])
end
redis.call('HSET', KEYS[4], 'hostVersion', host[2], 'closingAt', closing)
redis.call('ZADD', KEYS[5], ARGV[3], 'vc:' .. ARGV[1])
return {'CHANGED', version, #current, host[1], tonumber(host[2]), joined, left, closing}
