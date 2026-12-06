-- 감사 일괄 조회 — 한 방의 여러 사용자를 한 번에 대조한다. 쓰지 않는다.
--
-- 방 상태가 없어도 되살리지 않고 ABSENT만 돌려준다. 그 방의 판정은 호출자가 한다.
--
-- KEYS[1] 방 상태 hash  KEYS[2] 참여자 set  KEYS[3] 강퇴 set
-- ARGV[1..n] 대조할 userId
-- 반환 {상태 | ABSENT, {강퇴된 사용자...}, {참여자도 강퇴자도 아닌 사용자...}}

local status = redis.call('HGET', KEYS[1], 'status')
if not status then
  return {'ABSENT', {}, {}}
end
local kicked = {}
local non_members = {}
for _, user in ipairs(ARGV) do
  if redis.call('SISMEMBER', KEYS[3], user) == 1 then
    table.insert(kicked, user)
  elseif redis.call('SISMEMBER', KEYS[2], user) == 0 then
    table.insert(non_members, user)
  end
end
return {status, kicked, non_members}
