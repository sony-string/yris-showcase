-- 0177 · materialize 소유 · translation_cache.origin — 번역을 만든 제조법
--
-- 번역 캐시의 무효화 축(네임스페이스)이 「언어|모델|프롬프트 버전」에서 「언어|번역 세대」로 바뀌었다.
-- 같은 세대면 프롬프트 버전·모델이 달라도 캐시를 재사용한다 — 비용을 줄이려고 번역 프롬프트를 손봐도
-- 이미 옮긴 문자열을 다시 옮기지 않는다. 그 대신 어느 제조법으로 만든 번역인지는 행이 기억한다(뷰 제조
-- 기록의 번역 출처 목록과 「옛 제조법」 판정의 재료). 형식 = 「모델|프롬프트 버전」.
--
-- 빈 값 = v1.2.0 운영 번역이다. 1세대 네임스페이스는 그 시절 네임스페이스 문자열을 그대로 쓰므로(행을
-- 옮기지 않는다) 옛 행은 전부 v1.2.0 번역 프롬프트·모델로 만든 것이다.

ALTER TABLE translation_cache
    ADD COLUMN IF NOT EXISTS origin TEXT NOT NULL DEFAULT '';

COMMENT ON COLUMN translation_cache.origin IS
    '번역을 만든 제조법(모델|프롬프트 버전) — 빈 값 = v1.2.0 운영 번역';
