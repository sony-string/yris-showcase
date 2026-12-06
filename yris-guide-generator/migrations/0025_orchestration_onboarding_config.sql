-- 0025 · orchestration 소유 · onboarding_config
-- 작품 온보딩 설정. 유입은 **등록형** — 어드민 온보딩 폼이 쓰기 계약 ③ 등록 함수로 저장하고
-- 잡은 읽기·필수 재료 검증만 한다. 테이블 소유가 이 슬라이스인 이유는
-- 읽기·검증 주체와 소유를 일치시키기 위함이다.
-- 컬럼 = 등재 항목(작품 논리 참조·위키 진입점·블록 선택 집합·소스 토글·필러 구간 그룹·
-- 시즌 매핑 폴백). enum류는 TEXT+CHECK + 코드 레이어 검증 병행(공통 타입 규약).
--
-- ⚠️ ko.wikipedia 로스터 진입점 컬럼은 두지 않는다 — 운영자 입력 항목이 아니라 작품 타이틀에서
--    자동 유도하며, 해소 기록은 `anime_meta` 소재다(0026).
--
-- ⚠️ 필수 재료(위키 진입점·블록 선택 집합)를 NOT NULL로 못 박지 않는다: 결손 config는 잡이
--    **명시 거부**해야 하는 관측 대상이라(케이스 27 "config 부재/
--    필수 재료 결손") 표현 가능해야 한다. 비공백·≥1 강제는 등록 함수(쓰기 계약 ③)와
--    `orchestration.store.OnboardingConfig.is_complete`가 맡는다.

CREATE TABLE IF NOT EXISTS onboarding_config (
    anime_id                BIGINT PRIMARY KEY,          -- yris_core.anime PK 논리 참조(4항, 잠정 BIGINT)
    wiki_entrypoint         TEXT,                        -- 위키 진입점(NULL = 필수 재료 결손 → 잡 명시 거부)
    -- 블록 선택 집합 = 생성 모수(안 든 블록은 delta·뷰를 만들지 않음 — 코드 분기가 아니라 집합 크기
    -- 차이). 빈 배열 = 필수 재료 결손.
    block_selection         TEXT[] NOT NULL DEFAULT '{}',
    source_toggles          JSONB,                       -- 소스 토글(이미지 어댑터 등)
    filler_arc_groups       JSONB,                       -- 필러 구간 그룹
    season_mapping_fallback JSONB,                       -- 시즌 매핑 폴백(인접 보간 불가 회차의 어드민 매핑)
    -- DEFAULT는 INSERT에만 걸린다 — 등록 함수의 upsert UPDATE 분기가 `updated_at = now`를 명시
    -- SET 해야 재등록 시각이 갱신된다(갱신 트리거를 두지 않는 레포 관례).
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now(),

    -- 블록 enum 10종 밖 값 차단(contracts.enums.BLOCK_TYPES 병행 — 등록 함수도 같은 집합을 검증).
    CONSTRAINT onboarding_config_block_selection_ck CHECK (
        block_selection <@ ARRAY[
            'episode-summary', 'character-graph', 'season-summary', 'clue-board', 'timeline',
            'music-releases', 'world-memo', 'battle-record', 'deduction-board', 'ability-table'
        ]::TEXT[]
    ),
    -- 진입점 "비공백" 검증(등록 함수 몫)의 스키마 이중 방어. 공백 문자열은 결손이 아니라 **완전한
    -- config로 오판**된다(`OnboardingConfig.is_complete`의 `bool(...)`이 참) — 결손 표현(NULL)은
    -- 그대로 열어 두고 공백만 막는다.
    CONSTRAINT onboarding_config_wiki_entrypoint_ck CHECK (
        wiki_entrypoint IS NULL OR btrim(wiki_entrypoint) <> ''
    )
);
