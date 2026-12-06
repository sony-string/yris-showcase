-- 방 단위 복구 — Redis에서 빠진 열린 방을 RDS 방 행·참여 행으로 "없을 때만" 되살린다.
--
-- 여러 요청이 동시에 같은 방을 되살리려 해도 이 스크립트가 한 번만 쓴다(나머지는 SKIPPED). 입장 순서에는
-- 강퇴되지 않은 참여자만 넣는다 — 호출자가 걸러서 넘긴다. 시청자 점수는 0에서 다시 시작한다.
--
-- KEYS[1..15] room-create.lua와 같다   KEYS[16] 강퇴 set
-- ARGV[1..11] room-create.lua와 같다(방장·버전은 RDS 값)
-- ARGV[12] 참여자 JSON 배열  ARGV[13] 강퇴자 JSON 배열  ARGV[14] 입장 순서 JSON 배열 [[userId, epoch ms], ...]
-- ARGV[15] 입장 코드 해시 — RDS의 값, 비번방만 방 상태에 쓴다(공개방은 빈 문자열)
-- ARGV[16] 방 OTT — RDS 방 행의 값(SPEC-FDH-409-cowatch-api §3.7)
-- 반환 RESTORED · SKIPPED

if redis.call('EXISTS', KEYS[1]) == 1 then
  return 'SKIPPED'
end

local seq = redis.call('INCR', KEYS[5])
local created_at = tonumber(ARGV[9])

redis.call('HSET', KEYS[1],
  'status', 'LIVE', 'visibility', ARGV[2], 'title', ARGV[3], 'cowatchTitleId', ARGV[4],
  'startCowatchEpisodeId', ARGV[5], 'endCowatchEpisodeId', ARGV[6],
  'hostId', ARGV[7], 'hostVersion', ARGV[8], 'createdAt', ARGV[9], 'lobbySeq', seq)
if ARGV[2] == 'PRIVATE' and ARGV[15] ~= '' then
  redis.call('HSET', KEYS[1], 'joinCodeHash', ARGV[15])
end
if ARGV[16] and ARGV[16] ~= '' then
  redis.call('HSET', KEYS[1], 'provider', ARGV[16])
end

for _, user in ipairs(cjson.decode(ARGV[12])) do
  redis.call('SADD', KEYS[2], user)
end
for _, user in ipairs(cjson.decode(ARGV[13])) do
  redis.call('SADD', KEYS[16], user)
end
for _, entry in ipairs(cjson.decode(ARGV[14])) do
  redis.call('ZADD', KEYS[3], string.format('%.0f', entry[2]), entry[1])
end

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
return 'RESTORED'
