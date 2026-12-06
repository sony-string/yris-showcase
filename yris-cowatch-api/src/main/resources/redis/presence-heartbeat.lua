-- 생존 갱신 — 이 서버의 생존 점수를 지금으로 쓴다.
--
-- 점수가 없었거나 재구축 기준보다 오래됐으면 MISSING — Redis가 비었거나, 다른 서버가 이 서버를 죽은 서버로 보고
-- 쌍을 조각으로 지우던 중일 수 있어 로컬 표로 다시 쓴다.
--
-- KEYS[1] instances zset
-- ARGV[1] instanceId  ARGV[2] 지금(epoch ms)  ARGV[3] 재구축 기준(지금 − rebuild-after)
-- 반환 OK · MISSING

local score = redis.call('ZSCORE', KEYS[1], ARGV[1])
redis.call('ZADD', KEYS[1], ARGV[2], ARGV[1])
if (not score) or tonumber(score) < tonumber(ARGV[3]) then
  return 'MISSING'
end
return 'OK'
