-- 시청자 수 갱신 — 방 상태가 있을 때만 네 시청자 점수 집합의 기존 멤버를 고친다.
--
-- 끝난 방은 방 상태가 없어 아무것도 쓰지 않는다. ZADD XX라 집합에서 빠진 방을 되살리지 않는다.
--
-- KEYS[1] 방 상태 hash  KEYS[2..5] 시청자 점수 집합(all·공개 여부·작품·작품×공개 여부)
-- ARGV[1] roomId  ARGV[2] 시청자 수
-- 반환 UPDATED · ABSENT

if redis.call('EXISTS', KEYS[1]) == 0 then
  return 'ABSENT'
end
local seq = tonumber(redis.call('HGET', KEYS[1], 'lobbySeq'))
local score = string.format('%.0f', tonumber(ARGV[2]) * 10000000 + seq % 10000000)
for i = 2, 5 do
  redis.call('ZADD', KEYS[i], 'XX', score, ARGV[1])
end
return 'UPDATED'
