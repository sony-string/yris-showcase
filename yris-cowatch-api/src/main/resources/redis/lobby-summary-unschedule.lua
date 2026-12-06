-- 로비 요약 편성 시작 시각 지우기 — 편성이 다른 방으로 옮겨 간 옛 방의 scheduledStartsAt을 null로 쓴다(편성표 계약 「봇 방과 잇기」).
-- 요약이 없는 방(끝났거나 되살아나기 전)은 쓰지 않는다(요약을 새로 만들지 않는다). 나머지 칸은 풀었다 다시 쓴 그대로다.
--
-- KEYS[1] 로비 요약 hash
-- ARGV[1] roomId
-- 반환 PATCHED · SAME(이미 null) · ABSENT(요약 없음)

local summary = redis.call('HGET', KEYS[1], ARGV[1])
if not summary then
  return 'ABSENT'
end
local doc = cjson.decode(summary)
if doc.scheduledStartsAt == nil or doc.scheduledStartsAt == cjson.null then
  return 'SAME'
end
doc.scheduledStartsAt = cjson.null
redis.call('HSET', KEYS[1], ARGV[1], cjson.encode(doc))
return 'PATCHED'
