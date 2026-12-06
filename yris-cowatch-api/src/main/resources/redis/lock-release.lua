-- 소유 토큰이 같을 때만 잠금을 푼다 — 만료 뒤 다른 요청이 잡은 잠금을 앞 요청이 풀지 않게.
--
-- KEYS[1] 잠금 키   ARGV[1] 소유 토큰
-- 반환 1(풀었다) · 0

if redis.call('GET', KEYS[1]) == ARGV[1] then
  return redis.call('DEL', KEYS[1])
end
return 0
