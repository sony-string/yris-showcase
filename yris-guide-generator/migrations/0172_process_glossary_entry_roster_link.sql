-- 0172 · process 소유 · 글로서리 인물 행의 이름 연결 열
--
-- ① glossary_entry.roster_display_ko — 인물 행이 맞은 로스터 엔트리의 전체 표시명. 표기가 짧게 부른
--    이름 토막으로 줄어도(「Levi」→「리바이」) 로스터 전체 이름 행(「리바이 아커만」)과의 연결을 지킨다
--    (이름 정책이 로스터 행의 노출 근거를 이 연결로 잇는다 — 표기로 이으면 줄인 순간 끊긴다).
-- ② glossary_entry.retired_display_ko — 인물 행이 예전에 달았던 기계 표기 중 지금은 쓰지 않는 것.
--    번역 캐시에 옛 표기로 굳은 문장을 가려내 다시 옮기는 재료다(폐용 표기 0034와 달리 결정적 교체에는
--    쓰지 않는다 — 같은 문자열이 다른 이름의 정당한 표기일 수 있다).

ALTER TABLE glossary_entry
    ADD COLUMN IF NOT EXISTS roster_display_ko TEXT,
    ADD COLUMN IF NOT EXISTS retired_display_ko TEXT[] NOT NULL DEFAULT '{}';
