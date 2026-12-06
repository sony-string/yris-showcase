#!lua
-- accept: 접수 판정·등록 1회 (SPEC-FDH-112-api §5.2, ARCH §5 동일 순번 규칙)
-- 첫 줄 `#!lua`(플래그 없음): 메모리 가득(OOM)이면 Redis가 실행 전에 거절한다. 셔뱅이 없으면
-- OOM 검사가 "스크립트의 첫 쓰기"에만 걸려, 앞선 ZREMRANGEBYSCORE 뒤의 HSET이 그대로 통과한다.
-- KEYS[1] recall:chat:{uid}:{chatId}   KEYS[2] recall:quota:{uid}   KEYS[3] recall:resv:{uid}
-- ARGV[1] seq          ARGV[2] animeId      ARGV[3] lang         ARGV[4] textHash
-- ARGV[5] now(ms)      ARGV[6] deadlineAt(ms) ARGV[7] traceId    ARGV[8] chatId
-- ARGV[9] 대화 TTL(초)  ARGV[10] 예약 수명(ms) ARGV[11] 한도(대화 수) ARGV[12] 입력 한도
-- 반환 {code, lastSeq, status, deadlineAt, result, error, traceId, turns, utterances,
--       used, windowStart, earliestResv}
--   code: registered | duplicate | conflict | stale | state_invalid | in_progress
--         | turn_limit | quota_exhausted
--   earliestResv: quota_exhausted이고 한도 창이 없을 때 가장 이른 예약 만료 시각(ms)
local chat, quota, resv = KEYS[1], KEYS[2], KEYS[3]
local seqArg = ARGV[1]
local seq = tonumber(seqArg)
local animeId, lang, textHash = ARGV[2], ARGV[3], ARGV[4]
local nowArg = ARGV[5]
local now = tonumber(nowArg)
local deadlineAt, traceId, chatId = ARGV[6], ARGV[7], ARGV[8]
local chatTtl, resvMs = tonumber(ARGV[9]), tonumber(ARGV[10])
local quotaLimit, turnLimit = tonumber(ARGV[11]), tonumber(ARGV[12])
local p = 'msg:' .. seqArg .. ':'

-- 판정과 무관하게 해시가 있으면 TTL을 다시 설정하고, 스냅샷 필드를 돌려준다.
local function finish(code, earliestResv)
  local head = redis.call('HMGET', chat, 'lastSeq', 'turns', 'utterances')
  local rec = {false, false, false, false, false}
  if head[1] then
    local q = 'msg:' .. head[1] .. ':'
    rec = redis.call('HMGET', chat, q .. 'status', q .. 'deadlineAt', q .. 'result', q .. 'error', q .. 'traceId')
    redis.call('EXPIRE', chat, chatTtl)
  end
  local qv = redis.call('HMGET', quota, 'used', 'windowStart')
  return {code, head[1], rec[1], rec[2], rec[3], rec[4], rec[5], head[2], head[3], qv[1], qv[2],
          earliestResv or false}
end

local exists = redis.call('EXISTS', chat) == 1
local charged = '0'
if not exists then
  -- 1. 해시 없음: 첫 순번만 받음
  if seq ~= 1 then return finish('stale') end
else
  local h = redis.call('HMGET', chat, 'lastSeq', 'animeId', 'lang', 'turns', 'charged')
  local lastSeq = tonumber(h[1])
  -- 2. 이미 있는 순번: 입력 원문만 비교(작품·언어는 보지 않음)
  if seq <= lastSeq then
    if redis.call('HGET', chat, p .. 'textHash') == textHash then return finish('duplicate') end
    return finish('conflict')
  end
  -- 3. 순번 건너뜀
  if seq >= lastSeq + 2 then return finish('stale') end
  -- 4. 새 순번의 작품·언어 대조
  if h[2] ~= animeId or h[3] ~= lang then return finish('state_invalid') end
  -- 5. 직전 순번 진행 중 · 입력 한도
  local lastStatus = redis.call('HGET', chat, 'msg:' .. h[1] .. ':status')
  if lastStatus == 'queued' or lastStatus == 'running' then return finish('in_progress') end
  if tonumber(h[4]) >= turnLimit then return finish('turn_limit') end
  charged = h[5]
end

-- 6. 차감 전 대화: 만료 예약 정리 뒤 확정 차감 + 살아 있는 예약으로 한도 판정
if charged == '0' then
  redis.call('ZREMRANGEBYSCORE', resv, '-inf', nowArg)
  local used = tonumber(redis.call('HGET', quota, 'used') or '0')
  local held = redis.call('ZCARD', resv)
  if used + held >= quotaLimit then
    local earliest = false
    if redis.call('EXISTS', quota) == 0 and held > 0 then
      earliest = redis.call('ZRANGE', resv, 0, 0, 'WITHSCORES')[2]
    end
    return finish('quota_exhausted', earliest)
  end
end

-- 7. 등록
if not exists then
  redis.call('HSET', chat, 'animeId', animeId, 'lang', lang, 'turns', '0', 'charged', '0', 'utterances', '[]')
end
redis.call('HSET', chat,
  p .. 'textHash', textHash, p .. 'status', 'queued', p .. 'acceptedAt', nowArg,
  p .. 'deadlineAt', deadlineAt, p .. 'traceId', traceId, 'lastSeq', seqArg)
if charged == '0' then
  redis.call('ZADD', resv, now + resvMs, chatId)
  redis.call('PEXPIRE', resv, resvMs)
end
return finish('registered')
