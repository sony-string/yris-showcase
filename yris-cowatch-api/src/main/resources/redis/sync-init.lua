-- 동기화 초기 상태 — 상태가 없을 때만 시작 회차 0:00 준비중을 쓰고 침묵 예약을 지금 + 다시 잡는 간격으로 건다.
--
-- 버전은 지금(Redis TIME)이고 바뀜 버전도 같은 값이다. Redis를 잃고 다시 만든 상태도 옛 버전보다 크다. 방송은 하지 않는다.
-- 방장 보고가 아직 없으므로 hostReporting은 0이고 보고 순번·마지막 방송 칸은 쓰지 않는다.
-- 열린 방인지는 부른 쪽이 방 생성 사건의 스냅샷이나 방 찾기로 정한다 — A 방 상태 hash는 읽지 않는다(SD-20).
--
-- KEYS[1] 동기화 상태 hash   KEYS[2] 예약 zset
-- ARGV[1] roomId   ARGV[2] cowatchTitleId   ARGV[3] endCowatchEpisodeId   ARGV[4] 회차 JSON
-- ARGV[5] 방 OTT 영상 코드(링크 없으면 빈 문자열)   ARGV[6] runtimeMs(없으면 빈 문자열)   ARGV[7] final 1·0
-- ARGV[8] 준비중 n ms   ARGV[9] 다시 잡는 간격 ms   ARGV[10] 방 OTT(NETFLIX·TVING·COUPANG_PLAY)
-- 영상은 새 칸 videoId에, 넷플릭스 방은 옛 칸 netflixVideoId에도 같은 값을 쓴다(SPEC-FDH-409-cowatch-api §3.7)
-- 반환 {코드, 지금 ms, 상태 HGETALL...}  코드 CREATED · EXISTS

local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

local function fmt(n)
  return string.format('%.0f', n)
end

local function result(code)
  local out = {code, fmt(now)}
  for _, v in ipairs(redis.call('HGETALL', KEYS[1])) do
    table.insert(out, v)
  end
  return out
end

if redis.call('EXISTS', KEYS[1]) == 1 then
  return result('EXISTS')
end

redis.call('HSET', KEYS[1],
  'cowatchTitleId', ARGV[2], 'endCowatchEpisodeId', ARGV[3], 'episode', ARGV[4],
  'final', ARGV[7], 'status', 'PREPARING', 'positionMs', '0', 'referenceAt', fmt(now),
  'completed', '0', 'syncVersion', fmt(now), 'changeVersion', fmt(now),
  'reportIntervalMs', ARGV[8], 'hostReporting', '0', 'provider', ARGV[10])
if ARGV[5] ~= '' then
  redis.call('HSET', KEYS[1], 'videoId', ARGV[5])
  if ARGV[10] == 'NETFLIX' then
    redis.call('HSET', KEYS[1], 'netflixVideoId', ARGV[5])
  end
end
if ARGV[6] ~= '' then
  redis.call('HSET', KEYS[1], 'runtimeMs', ARGV[6])
end
redis.call('ZADD', KEYS[2], fmt(now + tonumber(ARGV[9])), ARGV[1] .. ':silence')
return result('CREATED')
