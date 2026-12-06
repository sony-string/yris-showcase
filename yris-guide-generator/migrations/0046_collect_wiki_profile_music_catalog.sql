-- 0046 · collect 소유 · wiki_profile(0005 확장) — 작품 음악 카탈로그 프로파일
--
-- 곡 목록 원천 ①(위키 작품 음악 카탈로그 수집 축)의 **작품별 설정**이다. 회차 페이지에는
-- 음악 정보가 원리적으로 없고(인포박스 `Ed`·`Ad`는 엔딩이 아니라 감독·작화감독) 실물은 작품 레벨
-- 음악 페이지의 OP/ED 위키테이블에 있다 — 그 페이지 이름과 절 이름이 위키마다 다르다.
--
-- 위치를 `wiki_profile`로 잡은 근거: plot 헤딩 프로파일과 **같은 질문에 답하는 값**이다
-- ("이 작품 위키를 어떻게 읽는가"). 한 표에 모아 두면 위키 편차 흡수 축이 한 곳이고, 재수집이
-- 사람 설정을 파괴하지 못하게 하는 병합 보호(`human_reviewed`)도 그대로 상속된다.
-- 대안이던 `onboarding_config`(0025 — orchestration 소유)는 **잡 파라미터 축**이라 잡마다 덮어쓰기
-- 병합(`_effective_toggles`)이 걸린다 — 위키 읽기 설정이 잡 지정으로 흔들릴 자리가 아니다.
--
-- ⚠️ 학습 대상이 아니다: 표본 헤딩에서 유도할 근거가 없어 **사람 등록** 값이고, 프로파일 재학습
--    (`merge_profile(relearn=True)`)이 이 두 컬럼을 비우지 않는다(비우면 재학습 한 번에 그 작품의
--    음악 축이 조용히 꺼져 06이 0건으로 회귀한다).
-- ⚠️ 둘 다 있어야 축이 선다(`WikiProfile.has_music_catalog`) — 페이지만 있고 절 매핑이 없으면 어느
--    표를 읽을지 모르고, 절만 있고 페이지가 없으면 읽을 문서가 없다. 부분 설정 = 미설정이다.

ALTER TABLE wiki_profile
    ADD COLUMN IF NOT EXISTS music_page TEXT NOT NULL DEFAULT '';

-- 곡 종류 → 절 헤딩 맵(예: {"OP": "Openings", "ED": "Endings"}). 절 안의 표 선택 규칙은 코드가
-- 갖는다(**절의 첫 위키테이블** — 실측상 뒤따르는 표는 스페셜·극장판이라 회차 번호 축이 아니다).
-- 종류 키 어휘 = `pipeline.collect.music.SONG_KINDS`(OP|ED|insert — insert는 수기 채널 전용).
ALTER TABLE wiki_profile
    ADD COLUMN IF NOT EXISTS music_sections JSONB NOT NULL DEFAULT '{}'::jsonb;

-- 절 맵은 객체여야 한다(배열·스칼라가 들어오면 파이썬 쪽 `dict(...)` 변환이 조용히 깨진다).
ALTER TABLE wiki_profile
    DROP CONSTRAINT IF EXISTS wiki_profile_music_sections_ck;
ALTER TABLE wiki_profile
    ADD CONSTRAINT wiki_profile_music_sections_ck
        CHECK (jsonb_typeof(music_sections) = 'object');
