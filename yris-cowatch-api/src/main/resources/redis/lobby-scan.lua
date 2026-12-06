-- 로비 검색용 — 고른 집합 전체를 정렬 방향대로 꺼내고 멤버마다 요약·전체 시청자 점수를 붙인다. 열린 방은 수백 개라 한 번에 읽는다.
--
-- KEYS[1] 고른 필터 집합  KEYS[2] 로비 요약 hash  KEYS[3] 전체 시청자 점수 집합
-- ARGV[1] 방향 desc · asc
-- 반환 [[멤버, 집합 점수, 요약 JSON 또는 nil, 시청자 점수 또는 nil], ...]

local entries
if ARGV[1] == 'desc' then
  entries = redis.call('ZRANGE', KEYS[1], 0, -1, 'REV', 'WITHSCORES')
else
  entries = redis.call('ZRANGE', KEYS[1], 0, -1, 'WITHSCORES')
end

local result = {}
local members = {}
for i = 1, #entries, 2 do
  members[#members + 1] = entries[i]
end
if #members > 0 then
  local summaries = redis.call('HMGET', KEYS[2], unpack(members))
  local viewers = redis.call('ZMSCORE', KEYS[3], unpack(members))
  for i = 1, #members do
    result[i] = {members[i], entries[2 * i], summaries[i], viewers[i]}
  end
end
return result
