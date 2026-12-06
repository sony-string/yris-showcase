-- 로비 요약 고치기 — 방장 또는 지금 회차 한 칸을 정본 값으로 바꾼다. 요약이 없는 방은 쓰지 않는다(요약을 새로 만들지 않는다).
--
-- 방장은 사건이 실어 온 값이 아니라 여기서 읽은 방 상태 hash의 방장으로 쓴다 — 서비스가 읽은 값을 넘기면 늦게 도착한 옛 사건이 새 방장을
-- 되돌릴 수 있다. 방 상태 hash가 없는 방(끝났거나 되살아나기 전)은 쓰지 않는다.
--
-- KEYS[1] 방 상태 hash  KEYS[2] 로비 요약 hash
-- ARGV[1] roomId  ARGV[2] host · episode  ARGV[3] 지금 회차 JSON(episode일 때)
-- 반환 PATCHED · SAME · ABSENT(요약 없음) · NO_STATE(방 상태 없음)

local summary = redis.call('HGET', KEYS[2], ARGV[1])
if not summary then
  return 'ABSENT'
end
local doc = cjson.decode(summary)
if ARGV[2] == 'host' then
  local host = redis.call('HGET', KEYS[1], 'hostId')
  if not host then
    return 'NO_STATE'
  end
  if doc.hostId == host then
    return 'SAME'
  end
  doc.hostId = host
else
  doc.nowEpisode = cjson.decode(ARGV[3])
end
redis.call('HSET', KEYS[2], ARGV[1], cjson.encode(doc))
return 'PATCHED'
