-- 방 생성 — 방 상태가 없을 때만 상태·참여자·입장 순서·로비 요약·필터 집합 여덟 개를 한 번에 쓴다.
--
-- 커밋 뒤 이 스크립트 전에 다른 요청이 같은 방을 먼저 되살렸으면 EXISTS를 돌려준다. 같은 RDS 행으로 쓴 상태라
-- 내용이 같으므로 호출자는 오류로 보지 않는다.
--
-- 점수는 double이 정확히 담는 정수 범위(2^53) 안이다. 문자열로 바꿀 때 %.0f를 쓴다 — Lua의 기본 변환은
-- 유효 숫자 14자리에서 반올림해 생성 점수(16자리)의 아래 자리를 잃는다.
--
-- KEYS[1] 방 상태 hash      KEYS[2] 참여자 set     KEYS[3] 입장 순서 zset
-- KEYS[4] 로비 요약 hash    KEYS[5] 일련번호       KEYS[6] 작품 집계(방 수)   KEYS[7] 작품 집계(작품 JSON)
-- KEYS[8..11] 시청자 점수 집합(all·공개 여부·작품·작품×공개 여부)
-- KEYS[12..15] 생성 점수 집합(같은 순서)
-- ARGV[1] roomId  ARGV[2] visibility  ARGV[3] title  ARGV[4] cowatchTitleId
-- ARGV[5] startCowatchEpisodeId  ARGV[6] endCowatchEpisodeId  ARGV[7] hostId  ARGV[8] hostVersion
-- ARGV[9] createdAt(epoch ms)  ARGV[10] 요약 JSON  ARGV[11] 작품 JSON {animeId, title{ko, en}}
-- ARGV[12] 입장 코드 해시 — 비번방만 방 상태에 쓴다(공개방은 빈 문자열)
-- ARGV[13] 방 OTT(NETFLIX·TVING·COUPANG_PLAY, SPEC-FDH-409-cowatch-api §3.7) — 방 상태 hash provider
-- 반환 CREATED · EXISTS

if redis.call('EXISTS', KEYS[1]) == 1 then
  return 'EXISTS'
end

local seq = redis.call('INCR', KEYS[5])
local created_at = tonumber(ARGV[9])

redis.call('HSET', KEYS[1],
  'status', 'LIVE', 'visibility', ARGV[2], 'title', ARGV[3], 'cowatchTitleId', ARGV[4],
  'startCowatchEpisodeId', ARGV[5], 'endCowatchEpisodeId', ARGV[6],
  'hostId', ARGV[7], 'hostVersion', ARGV[8], 'createdAt', ARGV[9], 'lobbySeq', seq)
if ARGV[2] == 'PRIVATE' and ARGV[12] ~= '' then
  redis.call('HSET', KEYS[1], 'joinCodeHash', ARGV[12])
end
if ARGV[13] and ARGV[13] ~= '' then
  redis.call('HSET', KEYS[1], 'provider', ARGV[13])
end
redis.call('SADD', KEYS[2], ARGV[7])
redis.call('ZADD', KEYS[3], string.format('%.0f', created_at), ARGV[7])

if redis.call('HSETNX', KEYS[4], ARGV[1], ARGV[10]) == 1 then
  redis.call('HINCRBY', KEYS[6], ARGV[4], 1)
  redis.call('HSET', KEYS[7], ARGV[4], ARGV[11])
end

local viewer_score = string.format('%.0f', seq % 10000000)
for i = 8, 11 do
  redis.call('ZADD', KEYS[i], viewer_score, ARGV[1])
end
local created_score = string.format('%.0f', created_at * 1000 + seq % 1000)
for i = 12, 15 do
  redis.call('ZADD', KEYS[i], created_score, ARGV[1])
end
return 'CREATED'
