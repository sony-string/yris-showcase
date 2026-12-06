-- 방장 알림 선점 — 같은 방장 버전의 방장 변경 방송을 서버 여러 대 중 한 번만 허락한다.
--
-- 저장된 값이 252 지금 방장 버전보다 크면 대체 초기화로 방이 옛 버전부터 다시 시작한 것이라 낡은 값으로 보고 덮어쓴다.
--
-- KEYS[1] 252 방 상태 hash  KEYS[2] member-version hash
-- ARGV[1] 알릴 방장 버전
-- 반환 ROOM_ABSENT · STALE · DUPLICATE · ANNOUNCE

if redis.call('EXISTS', KEYS[1]) == 0 then
  return 'ROOM_ABSENT'
end
local current = tonumber(redis.call('HGET', KEYS[1], 'hostVersion'))
local version = tonumber(ARGV[1])
if version < current then
  return 'STALE'
end
local announced = redis.call('HGET', KEYS[2], 'announcedHostVersion')
if announced and tonumber(announced) > current then
  redis.call('HSET', KEYS[2], 'announcedHostVersion', ARGV[1])
  return 'ANNOUNCE'
end
if announced and tonumber(announced) >= version then
  return 'DUPLICATE'
end
redis.call('HSET', KEYS[2], 'announcedHostVersion', ARGV[1])
return 'ANNOUNCE'
