-- 고아 멤버 청소 — 필터 집합 하나에서 로비 요약이 없는 멤버만 뺀다. 확인과 삭제를 한 번에 해 방금 생긴 방(생성 스크립트가 요약과 집합을
-- 함께 쓴다)을 지우지 않는다.
--
-- KEYS[1] 필터 집합  KEYS[2] 로비 요약 hash
-- 반환 뺀 멤버 목록

local removed = {}
for _, member in ipairs(redis.call('ZRANGE', KEYS[1], 0, -1)) do
  if redis.call('HEXISTS', KEYS[2], member) == 0 then
    redis.call('ZREM', KEYS[1], member)
    removed[#removed + 1] = member
  end
end
return removed
