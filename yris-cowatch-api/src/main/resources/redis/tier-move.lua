-- 티어표 이동 하나 — 올림 확인 → 잠금 확인 → 레이트리밋(방문자 번호·IP) → 보관 작품 확인 → 같은 줄 같은 키면 꼬리 → seq + 1 → 값 쓰기 → dirty·active.
-- 티어표 하나의 모든 이동이 이 스크립트 하나를 지나 seq가 정확히 1씩 오른다. 같은 줄 안의 정렬 키는 저장 전에 서로 다르게 맞춘다.
--
-- KEYS[1] 상태 HASH   KEYS[2] dirty SET   KEYS[3] active ZSET   KEYS[4] 방문자 번호 버킷   KEYS[5] IP 버킷
-- ARGV[1] boardId   ARGV[2] itemId   ARGV[3] 줄(S·A·B·C·D·U)   ARGV[4] 정렬 키(U면 빈 값)
-- ARGV[5]·ARGV[6]·ARGV[7] 꼬리 후보 셋(4글자)   ARGV[8] 보관 작품이면 '1'
-- ARGV[9..11] 방문자 번호 버킷 burst·refill·per(ms)   ARGV[12..14] IP 버킷
-- 반환 {'ok', seq, 저장 키, epoch} · {'not-loaded'} · {'board-locked'} · {'rate-limited'} · {'item-not-found'} · {'collision'}

if redis.call('EXISTS', KEYS[1]) == 0 then
  return {'not-loaded'}
end
if redis.call('HGET', KEYS[1], 'locked') == '1' then
  return {'board-locked'}
end

local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

local function refill(key, burst, amount, per)
  local b = redis.call('HMGET', key, 't', 'ts')
  local tokens, ts = tonumber(b[1]), tonumber(b[2])
  if not tokens or not ts then
    tokens, ts = burst, now
  end
  return math.min(burst, tokens + math.max(0, now - ts) * amount / per)
end
local vb, va, vp = tonumber(ARGV[9]), tonumber(ARGV[10]), tonumber(ARGV[11])
local ib, ia, ip = tonumber(ARGV[12]), tonumber(ARGV[13]), tonumber(ARGV[14])
local visitorTokens = refill(KEYS[4], vb, va, vp)
local ipTokens = refill(KEYS[5], ib, ia, ip)
if visitorTokens < 1 or ipTokens < 1 then
  return {'rate-limited'}
end
redis.call('HSET', KEYS[4], 't', visitorTokens - 1, 'ts', now)
redis.call('PEXPIRE', KEYS[4], math.ceil(vb * vp / va))
redis.call('HSET', KEYS[5], 't', ipTokens - 1, 'ts', now)
redis.call('PEXPIRE', KEYS[5], math.ceil(ib * ip / ia))

local field = 'i:' .. ARGV[2]
if ARGV[8] == '1' then
  local current = redis.call('HGET', KEYS[1], field)
  if not current or string.sub(current, 1, 1) == 'U' then
    return {'item-not-found'}
  end
end

local key = ARGV[4]
if ARGV[3] ~= 'U' then
  local used = {}
  local all = redis.call('HGETALL', KEYS[1])
  for i = 1, #all, 2 do
    local f = all[i]
    if f ~= field and string.sub(f, 1, 2) == 'i:' then
      local tier, k = string.match(all[i + 1], '^(%a)|([^|]*)|')
      if tier == ARGV[3] then
        used[k] = true
      end
    end
  end
  if used[key] then
    local picked = nil
    for i = 5, 7 do
      if not used[ARGV[4] .. ARGV[i]] then
        picked = ARGV[4] .. ARGV[i]
        break
      end
    end
    if not picked then
      return {'collision'}
    end
    key = picked
  end
end

local seq = redis.call('HINCRBY', KEYS[1], 'seq', 1)
redis.call('HSET', KEYS[1], field, ARGV[3] .. '|' .. key .. '|' .. seq, 'at', now)
redis.call('SADD', KEYS[2], ARGV[1])
redis.call('ZADD', KEYS[3], now, ARGV[1])
return {'ok', seq, key, redis.call('HGET', KEYS[1], 'epoch') or ''}
