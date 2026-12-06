-- 죽은 서버 정리 — 그 서버의 쌍을 조각(최대 ARGV[5]개)씩 색인에서 꺼내 연결 제거 규칙으로 지운다.
--
-- 끊김 시각은 그 서버의 마지막 생존 갱신(강제면 인자 시각)이고 유예·빈 방 마감은 그 시각 + 기간이다. 빈 방은 확장으로
-- 연결한 회원이 0인 방이다(비회원 표시에 있는 사용자는 세지 않는다). 색인이 비면
-- 생존 원소를 지우고 CLEANED, 남으면 PARTIAL — 생존 원소를 남겨 두어 다른 서버가 이어 받게 한다. 방별 키 이름은
-- 접두 인자로 이 안에서 만든다(운영 Redis는 단일 노드다).
--
-- KEYS[1] instances zset  KEYS[2] timers zset  KEYS[3] 대상 서버 instance 색인 set
-- ARGV[1] 대상 instanceId  ARGV[2] 생존 기준(지금 − dead-after)  ARGV[3] 강제 1·0  ARGV[4] 강제일 때 끊김 시각
-- ARGV[5] 조각 크기  ARGV[6] 유예 기간(ms)  ARGV[7] 빈 방 기간(ms)  ARGV[8] 예약 시각
-- ARGV[9] presence 방 키 접두  ARGV[10] 252 방 키 접두
-- 반환 {결과 ABSENT·ALIVE·PARTIAL·CLEANED, 이번 조각 쌍 수, 이번 조각에서 건 유예 수}

-- 지금 방장 버전보다 뒤처진 유예를 지우거나 덮기 전에 방 단위 복구 표시(유예 버전 → 부재 방장)와 복구 원소를 남긴다 —
-- 그 유예의 위임이 반영됐는데 교체 뒤 처리가 빠졌을 수 있어, 스윕이 방 처리 잠금 아래에서 빠진 기록·방송을 잇는다.
local function mark_stale(grace_key, stale_key, timers_key, room, current_version, due)
  local grace = redis.call('HMGET', grace_key, 'absentHost', 'hostVersion')
  if grace[1] and grace[2] and current_version and tonumber(current_version) > tonumber(grace[2]) then
    redis.call('HSET', stale_key, grace[2], grace[1])
    redis.call('ZADD', timers_key, 'LT', due, 'stale:' .. room)
  end
end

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

local score = redis.call('ZSCORE', KEYS[1], ARGV[1])
if not score then
  return {'ABSENT', 0, 0}
end
if ARGV[3] ~= '1' and tonumber(score) >= tonumber(ARGV[2]) then
  return {'ALIVE', 0, 0}
end

local at = tonumber(score)
if ARGV[3] == '1' then
  at = tonumber(ARGV[4])
end
local grace_deadline = string.format('%.0f', at + tonumber(ARGV[6]))
local empty_deadline = string.format('%.0f', at + tonumber(ARGV[7]))

local batch = redis.call('SPOP', KEYS[3], tonumber(ARGV[5]))
local reserve = {}
local graces = 0
for _, pair in ipairs(batch) do
  local room, conn = string.match(pair, '^([^|]*)|(.*)$')
  local users = ARGV[9] .. room .. ':users'
  local conns = ARGV[9] .. room .. ':conns'
  local grace = ARGV[9] .. room .. ':host-grace'
  local stale = ARGV[9] .. room .. ':host-stale'
  local guests = ARGV[9] .. room .. ':guests'
  local value = redis.call('HGET', conns, conn)
  if value then
    local user = string.match(value, '^([^|]*)|')
    redis.call('HDEL', conns, conn)
    local last = false
    if redis.call('HINCRBY', users, user, -1) <= 0 then
      redis.call('HDEL', users, user)
      last = true
    end
    local info = ARGV[10] .. room .. ':info'
    if redis.call('EXISTS', info) == 1 then
      if members_connected(users, guests) == 0 then
        redis.call('ZADD', KEYS[2], 'NX', empty_deadline, 'empty:' .. room)
      end
      local host = redis.call('HMGET', info, 'hostId', 'hostVersion')
      if last and user == host[1] and redis.call('HGET', grace, 'absentHost') ~= host[1] then
        mark_stale(grace, stale, KEYS[2], room, host[2], ARGV[8])
        redis.call('DEL', grace)
        redis.call('HSET', grace, 'absentHost', user, 'hostVersion', host[2], 'held', '0')
        redis.call('ZADD', KEYS[2], grace_deadline, 'grace:' .. room)
        graces = graces + 1
      end
      if last then
        reserve[room] = true
      end
    end
  end
end
for room in pairs(reserve) do
  redis.call('ZADD', KEYS[2], 'GT', ARGV[8], 'vc:' .. room)
end

if redis.call('SCARD', KEYS[3]) == 0 then
  redis.call('ZREM', KEYS[1], ARGV[1])
  return {'CLEANED', #batch, graces}
end
return {'PARTIAL', #batch, graces}
