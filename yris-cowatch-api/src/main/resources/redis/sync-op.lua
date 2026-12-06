-- 동기화 보고·침묵·교체 하나 — 방장 확인(A 방 상태 hash)·판정·쓰기·버전·예약 갱신을 한 번에 한다.
--
-- 지금은 이 스크립트 안의 TIME이다(Redis 7 효과 복제라 읽은 뒤 쓸 수 있다). 앱 서버 시계는 쓰지 않는다.
-- A 방 상태 hash를 읽는 동기화 스크립트는 이것 하나다(SD-20). status·hostId·hostVersion만 읽고 쓰지 않는다.
-- 점수·시각을 문자열로 바꿀 때 %.0f를 쓴다 — Lua 기본 변환은 유효 숫자 14자리에서 반올림한다.
--
-- KEYS[1] 동기화 상태 hash   KEYS[2] 예약 zset   KEYS[3] A 방 상태 hash
-- ARGV[1] 종류(report·silence·host-changed)   ARGV[2] 보고자 uid(보고만)
-- ARGV[3] hostVersion(보고는 보고 값, 교체는 사건 값)   ARGV[4] seq(보고만)
-- ARGV[5] 회차 ID(보고만)   ARGV[6] 위치(보고만)   ARGV[7] status(보고만)   ARGV[8] cause(보고만)
-- ARGV[9] 읽은 예약 점수(침묵만)   ARGV[10] 다음 회차 JSON(cause episode만) {"type":"NEXT", …}
-- ARGV[11] roomId   ARGV[12..15] n 넷(재생·그 밖·교체 직후·부하) ms   ARGV[16] 교체 직후 횟수
-- ARGV[17] 다시 잡는 간격 ms   ARGV[18] 부하 단계 1·0   ARGV[19] 보고 OTT(보고만, 그 밖 빈 문자열)
-- 반환 {코드, 지금 ms, 사유(DROPPED) 또는 방송 원인(OK·EPISODE·COMPLETED) 또는 빈 문자열, 상태 HGETALL...}
--   상태는 OK·EPISODE·COMPLETED만 싣는다
--   코드 OK · EPISODE · COMPLETED · STORED · DROPPED · UNCHANGED · SKIPPED · GONE · NO_STATE · RESTORE_NEEDED · ROOM_ENDED

local kind = ARGV[1]
local reporter = ARGV[2]
local version_arg = ARGV[3]
local seq_arg = ARGV[4]
local report_episode = tonumber(ARGV[5])
local position_arg = ARGV[6]
local report_status = ARGV[7]
local cause = ARGV[8]
local read_score = ARGV[9]
local next_json = ARGV[10]
local room_id = ARGV[11]
local n_playing = tonumber(ARGV[12])
local n_idle = tonumber(ARGV[13])
local n_fast = tonumber(ARGV[14])
local n_load = tonumber(ARGV[15])
local fast_count = tonumber(ARGV[16])
local recheck_ms = tonumber(ARGV[17])
local loaded = ARGV[18] == '1'
local report_provider = ARGV[19]

local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

local silence = room_id .. ':silence'

-- 배포 전 모양의 칸 — 읽지 않고, 상태를 쓸 때 지운다(LD-15)
local LEGACY = {'autoPlayArmed', 'autoPlayAt', 'hostVideoId', 'hostVideoHostVersion', 'lastRequestId'}

local function fmt(n)
  return string.format('%.0f', n)
end

local function result(code, detail)
  local out = {code, fmt(now), detail or ''}
  if code == 'OK' or code == 'EPISODE' or code == 'COMPLETED' then
    for _, v in ipairs(redis.call('HGETALL', KEYS[1])) do
      table.insert(out, v)
    end
  end
  return out
end

-- 1. 침묵은 읽은 점수 그대로일 때만 — 다른 서버가 먼저 처리했거나 보고가 미뤘으면 손대지 않는다
if kind == 'silence' then
  local score = redis.call('ZSCORE', KEYS[2], silence)
  if not score or tonumber(score) ~= tonumber(read_score) then
    return result('GONE')
  end
end

-- 2·3. A 방 상태
local info = redis.call('HMGET', KEYS[3], 'status', 'hostId', 'hostVersion')
if not info[1] then
  return result('RESTORE_NEEDED')
end
if info[1] ~= 'LIVE' then
  return result('ROOM_ENDED')
end
local host_id = info[2]
local host_version = tonumber(info[3])

-- 4. 동기화 상태
if redis.call('EXISTS', KEYS[1]) == 0 then
  if kind == 'silence' then
    redis.call('ZREM', KEYS[2], silence)
  end
  return result('NO_STATE')
end

local s = {}
local flat = redis.call('HGETALL', KEYS[1])
for i = 1, #flat, 2 do
  s[flat[i]] = flat[i + 1]
end

-- 5. 방장 확인 — 보고자가 A의 지금 방장이고 방장 버전이 같아야 한다(SD-12)
if kind == 'report' then
  if reporter ~= host_id or tonumber(version_arg) ~= host_version then
    return result('DROPPED', 'not-host')
  end
end

-- 6. 완료 뒤
if s.completed == '1' then
  if kind == 'report' then
    return result('DROPPED', 'completed')
  end
  if kind == 'host-changed' then
    return result('UNCHANGED')
  end
  redis.call('ZADD', KEYS[2], fmt(now + recheck_ms), silence)
  return result('SKIPPED')
end

-- 보고 전 n — 칸이 없는 옛 hash는 재생 상태의 기본값
local previous_n = tonumber(s.reportIntervalMs)
if not previous_n then
  if s.status == 'PLAYING' then
    previous_n = n_playing
  else
    previous_n = n_idle
  end
end

-- n(SPEC §5.7) — 교체 직후 횟수가 남으면 2초, 아니면 재생 상태별, 부하 단계면 그보다 작지 않게
local function interval(status, fast)
  local n
  if fast > 0 then
    n = n_fast
  elseif status == 'PLAYING' then
    n = n_playing
  else
    n = n_idle
  end
  if loaded and n < n_load then
    n = n_load
  end
  return n
end

-- 버전(LD-10) = 지금, 이전 이하이면 이전 + 1. 옛 칸 다섯도 지운다
local function bump()
  local previous = tonumber(s.syncVersion) or 0
  local version = now
  if version <= previous then
    version = previous + 1
  end
  redis.call('HSET', KEYS[1], 'syncVersion', fmt(version))
  redis.call('HDEL', KEYS[1], unpack(LEGACY))
  return version
end

local function encode_episode(e)
  local function num(v)
    if v == nil or v == cjson.null then
      return 'null'
    end
    return fmt(v)
  end
  return '{"cowatchEpisodeId":' .. num(e.cowatchEpisodeId) .. ',"season":' .. num(e.season)
      .. ',"episode":' .. num(e.episode) .. '}'
end

if kind == 'report' then
  -- 6b. 다른 OTT — 싱크 상태 provider(칸이 없는 옛 상태는 NETFLIX)와 보고 OTT가 같아야 한다(LD-5)
  if report_provider ~= (s.provider or 'NETFLIX') then
    return result('DROPPED', 'provider-mismatch')
  end
  -- 7. 다른 회차
  local episode_id = tonumber(cjson.decode(s.episode).cowatchEpisodeId)
  if report_episode ~= episode_id then
    return result('DROPPED', 'episode-mismatch')
  end
  -- 8. 순번 역행 — newhost는 순번과 관계없이 받는다(LD-12)
  local seq = tonumber(seq_arg)
  if cause ~= 'newhost' and tonumber(version_arg) == tonumber(s.reportHostVersion)
      and seq <= (tonumber(s.reportSeq) or 0) then
    return result('DROPPED', 'stale')
  end

  local next_episode = nil
  if cause == 'episode' then
    if next_json == '' then
      return result('DROPPED', 'not-next-episode')
    end
    next_episode = cjson.decode(next_json)
    if next_episode.type ~= 'NEXT' then
      return result('DROPPED', 'not-next-episode')
    end
  end

  -- 재생 상태 — ENDED는 PAUSED, 준비중은 PLAYING 보고가 올 때까지 유지(회차 바뀜은 유지 없음)
  local reported = report_status
  if reported == 'ENDED' then
    reported = 'PAUSED'
  end
  local status = reported
  if not next_episode and s.status == 'PREPARING' and report_status ~= 'PLAYING' then
    status = 'PREPARING'
  end

  -- 종료 회차 완료(SD-32) — 위치가 러닝타임 이상이거나 ENDED
  local completes = false
  if not next_episode and s.final == '1' then
    local runtime = tonumber(s.runtimeMs)
    if report_status == 'ENDED' or (runtime and tonumber(position_arg) >= runtime) then
      completes = true
      status = 'PAUSED'
    end
  end

  local fast = tonumber(s.fastReportsLeft) or 0
  if cause == 'newhost' then
    fast = fast_count
  elseif fast > 0 then
    fast = fast - 1
  end
  local n = interval(status, fast)

  redis.call('HSET', KEYS[1],
    'status', status, 'positionMs', position_arg, 'referenceAt', fmt(now),
    'reportHostVersion', version_arg, 'reportSeq', seq_arg, 'hostReporting', '1',
    'reportIntervalMs', fmt(n))
  if fast > 0 then
    redis.call('HSET', KEYS[1], 'fastReportsLeft', fmt(fast))
  else
    redis.call('HDEL', KEYS[1], 'fastReportsLeft')
  end
  if next_episode then
    redis.call('HSET', KEYS[1],
      'episode', encode_episode(next_episode.episode), 'final', next_episode.final and '1' or '0')
    -- 새 칸 videoId는 방 OTT 다음 회차 영상, 옛 칸 netflixVideoId는 넷플릭스 방만 같은 값(그 밖 OTT 방은 null → 지움)
    if next_episode.videoId and next_episode.videoId ~= cjson.null then
      redis.call('HSET', KEYS[1], 'videoId', next_episode.videoId)
    else
      redis.call('HDEL', KEYS[1], 'videoId')
    end
    if next_episode.netflixVideoId and next_episode.netflixVideoId ~= cjson.null then
      redis.call('HSET', KEYS[1], 'netflixVideoId', next_episode.netflixVideoId)
    else
      redis.call('HDEL', KEYS[1], 'netflixVideoId')
    end
    if next_episode.runtimeMs and next_episode.runtimeMs ~= cjson.null then
      redis.call('HSET', KEYS[1], 'runtimeMs', fmt(next_episode.runtimeMs))
    else
      redis.call('HDEL', KEYS[1], 'runtimeMs')
    end
  end
  if completes then
    redis.call('HSET', KEYS[1], 'completed', '1')
  end

  -- 침묵 마감 = 지금 + 3 × max(보고 전 n, 새 n)
  local longer = previous_n
  if n > longer then
    longer = n
  end
  redis.call('ZADD', KEYS[2], fmt(now + 3 * longer), silence)

  local version = bump()
  if cause ~= 'tick' then
    redis.call('HSET', KEYS[1], 'changeVersion', fmt(version), 'lastCause', cause)
  end

  local code = 'OK'
  local detail = cause
  if next_episode then
    code = 'EPISODE'
  elseif completes then
    code = 'COMPLETED'
  elseif cause == 'tick' then
    if n ~= previous_n then
      detail = 'interval'
    else
      -- 서버 하한(LD-5) — 신호가 살아 있고 마지막 방송 뒤 보고 전 n / 2 안이면 저장만
      local last = tonumber(s.lastBroadcastAt)
      if s.hostReporting == '1' and last and now - last < previous_n / 2 then
        code = 'STORED'
        detail = nil
      end
    end
  end
  if code ~= 'STORED' then
    redis.call('HSET', KEYS[1], 'lastBroadcastAt', fmt(now))
  end
  return result(code, detail)
end

-- 침묵 마감 — 신호가 살아 있었으면 「방장 신호 없음」으로 한 번 방송. 둘 다 예약을 다시 잡아 끝난 방 정리를 맡긴다
if kind == 'silence' then
  redis.call('ZADD', KEYS[2], fmt(now + recheck_ms), silence)
  if s.hostReporting ~= '1' then
    return result('SKIPPED')
  end
  redis.call('HSET', KEYS[1], 'hostReporting', '0', 'lastBroadcastAt', fmt(now))
  bump()
  return result('OK', 'silence')
end

-- 방장 교체 — A의 지금 버전이 사건 버전이고 마지막 보고 버전보다 클 때만(멱등)
if kind == 'host-changed' then
  local event_version = tonumber(version_arg)
  if host_version ~= event_version or event_version <= (tonumber(s.reportHostVersion) or -1) then
    return result('UNCHANGED')
  end
  redis.call('HSET', KEYS[1],
    'hostReporting', '0', 'reportHostVersion', version_arg,
    'reportIntervalMs', fmt(interval(s.status, fast_count)), 'lastBroadcastAt', fmt(now))
  if fast_count > 0 then
    redis.call('HSET', KEYS[1], 'fastReportsLeft', fmt(fast_count))
  else
    redis.call('HDEL', KEYS[1], 'fastReportsLeft')
  end
  redis.call('HDEL', KEYS[1], 'reportSeq')
  redis.call('ZADD', KEYS[2], fmt(now + recheck_ms), silence)
  bump()
  return result('OK', 'host-changed')
end

return redis.error_reply('unknown sync op kind: ' .. kind)
