-- 스냅샷용 참여자 목록 — 발행 집합과 그 버전을 한 번에 읽는다. 쓰지 않는다. 버전이 없으면 0과 빈 목록.
--
-- KEYS[1] published set  KEYS[2] member-version hash
-- 반환 {버전, {userId…}}

local version = redis.call('HGET', KEYS[2], 'version')
if not version then
  return {0, {}}
end
return {tonumber(version), redis.call('SMEMBERS', KEYS[1])}
