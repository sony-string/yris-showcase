-- 요약만 빠진 방 되살리기 — 방 상태 hash는 있는데 로비 요약이 없는 방에 요약·필터 집합 여덟 개·작품 집계를 다시 쓴다.
--
-- 요약을 HSETNX로 넣어 성공했을 때만 집합·집계를 올린다 — 겹친 복구가 집계를 두 번 올리지 않게. 점수는 방 생성 스크립트의 점수 공식을 여기서 방 상태의
-- createdAt·lobbySeq로 계산한다(시청자 점수는 전체 시청자 점수 집합에 있으면 그 값, 없으면 시청자 0). 점수는 Lua 숫자 그대로 ZADD에
-- 넘긴다 — 문자열로 이어 붙이면 1.7e15대 정수가 유효 숫자 14자리로 잘린다. 방 상태 hash를 통째로 복사하지 않는다(비밀번호 해시가 섞이지
-- 않게).
--
-- KEYS[1] 방 상태 hash  KEYS[2] 로비 요약 hash  KEYS[3] 작품 집계(방 수)  KEYS[4] 작품 집계(작품 JSON)
-- KEYS[5..8] 시청자 점수 집합(all·공개 여부·작품·작품×공개 여부)  KEYS[9..12] 생성 점수 집합(같은 순서)
-- ARGV[1] roomId  ARGV[2] 요약 JSON  ARGV[3] cowatchTitleId
-- ARGV[4] 작품 JSON {animeId, title{ko, en}} — 요약 anime의 animeId·작품명과 같은 값
-- 반환 RESTORED · EXISTS(요약이 이미 있다) · ABSENT(방 상태가 없다)

if redis.call('EXISTS', KEYS[1]) == 0 then
  return 'ABSENT'
end
if redis.call('HSETNX', KEYS[2], ARGV[1], ARGV[2]) == 0 then
  return 'EXISTS'
end
redis.call('HINCRBY', KEYS[3], ARGV[3], 1)
redis.call('HSET', KEYS[4], ARGV[3], ARGV[4])

local created_at = tonumber(redis.call('HGET', KEYS[1], 'createdAt'))
local seq = tonumber(redis.call('HGET', KEYS[1], 'lobbySeq'))
local current = redis.call('ZSCORE', KEYS[5], ARGV[1])
local viewer_score = current and tonumber(current) or (seq % 10000000)
for i = 5, 8 do
  redis.call('ZADD', KEYS[i], 'NX', viewer_score, ARGV[1])
end
local created_score = created_at * 1000 + seq % 1000
for i = 9, 12 do
  redis.call('ZADD', KEYS[i], 'NX', created_score, ARGV[1])
end
return 'RESTORED'
