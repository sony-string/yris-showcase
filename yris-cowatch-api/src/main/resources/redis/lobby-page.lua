-- 로비 한 페이지 — 고른 집합에서 커서 점수 다음(배타) 멤버를 정렬 방향대로 꺼내고, 그 멤버의 요약·전체 시청자 점수와 집합 크기를
-- 한 번에 읽는다. 한 번에 돌려 방 종료와 겹쳐도 한 시점의 결과다.
--
-- 요약이 없는 멤버(고아)도 꺼낸 수에 들고 항목에 요약 자리를 false(nil)로 둔다 — 다음 커서를 그 멤버 점수로 정해야 페이지가 끊기지 않는다.
--
-- KEYS[1] 고른 필터 집합  KEYS[2] 로비 요약 hash  KEYS[3] 전체 시청자 점수 집합
-- ARGV[1] 커서 점수(없으면 빈 문자열)  ARGV[2] 방향 desc · asc  ARGV[3] 꺼낼 수
-- 반환 [[멤버, 집합 점수, 요약 JSON 또는 nil, 시청자 점수 또는 nil], ..., 집합 크기]

local entries
if ARGV[2] == 'desc' then
  local max = ARGV[1] == '' and '+inf' or ('(' .. ARGV[1])
  entries = redis.call('ZRANGE', KEYS[1], max, '-inf', 'BYSCORE', 'REV', 'LIMIT', 0, ARGV[3], 'WITHSCORES')
else
  local min = ARGV[1] == '' and '-inf' or ('(' .. ARGV[1])
  entries = redis.call('ZRANGE', KEYS[1], min, '+inf', 'BYSCORE', 'LIMIT', 0, ARGV[3], 'WITHSCORES')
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
result[#result + 1] = redis.call('ZCARD', KEYS[1])
return result
