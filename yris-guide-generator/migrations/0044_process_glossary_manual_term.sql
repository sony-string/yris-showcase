-- 0044 · process 소유 · glossary_manual_term(신설) + glossary_entry match_stage 값 집합 개정
--
-- **비인물 KO 소스 계층의 수기 사전을 실체화한다**. 종전 프로덕션은 `term_ko_sources`가 빈 맵
-- 2개를 항구 반환해 비인물 표기가 전건 LLM 직행이었고(실검수 25건 전량), 같은 개념의 표기 분열
-- (「위대한 항로」/「그랜드 라인」·「레드 라인」/「레드라인」)을 수렴시킬 채널 자체가 없었다.
--
-- 유입은 **등록형**이다 — 어드민이 계약 쓰기 함수(0045 `contract.register_manual_term`)로 저장하고
-- 파이프라인은 읽기만 한다(`onboarding_config` 0025·메타 교정 0033과 같은 관례). 값 권위는 사람이라
-- 재수집·LLM 재생성이 이 표를 덮지 않는다(작품 KO 타이틀과 동형).
--
-- ⚠️ **키는 원 표면이 아니라 정규화 표면**(`surface_key` 생성 열)이다: 「Red Line」과 「Red-Line」이
--    별개 행으로 등재되면 수렴 채널이 도리어 분열을 영속시킨다. 정규화 규칙은 파이썬 매칭 정규화
--    (`pipeline.process.glossary.normalize_surface_key` — 공백·가운뎃점·하이픈·어깨점·마침표 제거 +
--    소문자)와 **같은 문자류**이며, 생성 열이라 직접 INSERT로 우회할 수 없다. 파이썬 규칙이 SQL 규칙의
--    상위집합(유니코드 공백까지 제거)이라 조회는 항상 성립한다 — 정합은 `-m pg` 왕복 테스트가 고정한다.
-- ⚠️ `display_ko`는 NOT NULL이다 — 등재는 "이 표기로 쓴다"는 뜻이고, 값 없는 등재는 의미가 없다
--    (미확보 표현은 `glossary_entry.display_ko IS NULL` 축이 이미 담당한다). 등재 철회 경로는 이번
--    범위 밖(계약 함수는 등록·교정 2행위만).

CREATE TABLE IF NOT EXISTS glossary_manual_term (
    anime_id    BIGINT NOT NULL,             -- yris_core.anime PK 논리 참조(잠정 BIGINT — core 확정 종속)
    surface_en  TEXT NOT NULL,               -- 원 표면 EN(등재 시 입력 그대로 — 진단·어드민 표시)
    -- 정규화 표면 = 유일성 축. 파이썬 `normalize_surface_key`와 같은 문자류(생성 열 = 우회 불가).
    surface_key TEXT NOT NULL GENERATED ALWAYS AS (
                    lower(regexp_replace(surface_en, '[[:space:]·・''’.-]', '', 'g'))
                ) STORED,
    display_ko  TEXT NOT NULL,               -- 등재 KO 표기(사람 권위 — 재수집·LLM 비덮어쓰기)
    actor_id    BIGINT,                      -- 등록·교정자(감사 — 계약 함수가 필수 강제)
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- DEFAULT는 INSERT에만 걸린다 — 계약 함수의 upsert UPDATE 분기가 `updated_at = now`를 명시 SET
    -- 해야 재등록(교정) 시각이 갱신된다(갱신 트리거를 두지 않는 레포 관례 — 0025 선례).
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),

    PRIMARY KEY (anime_id, surface_key),

    -- 공백 표면·공백 표기는 "등재됐는데 아무것도 지정하지 않은" 행이 된다(계약 함수 검증의 이중 방어).
    CONSTRAINT glossary_manual_term_surface_en_ck CHECK (btrim(surface_en) <> ''),
    CONSTRAINT glossary_manual_term_display_ko_ck CHECK (btrim(display_ko) <> ''),
    -- 정규화 결과가 빈 문자열인 표면(구두점·분리자뿐)은 어떤 표면과도 대조되지 않는 유령 행이다.
    CONSTRAINT glossary_manual_term_surface_key_ck CHECK (surface_key <> '')
);

-- 소비는 작품 단위 전량 읽기(작품당 행이 용어 수 규모 — 글로서리 생성이 맵으로 받아 대조한다).
CREATE INDEX IF NOT EXISTS glossary_manual_term_by_anime
    ON glossary_manual_term (anime_id, surface_key);

-- ══════════════════════════════════════════════════════════════════════
-- glossary_entry.match_stage 값 집합 개정 — 의미역·수기 사전 2종 신설
-- ══════════════════════════════════════════════════════════════════════
-- 종전 4종(exact-key·fuzzy·llm-judge·transliteration)에서는 **의미역 번역이 음차 버킷에 섞여 기록**돼
-- (「Devil Fruit」→「악마의 열매」가 `transliteration`) 결정적 단계 승급률 지표(MON-5)가 의미를 잃었고,
-- 수기 사전 유래 표기를 ko.wikipedia 정확 키와 구별할 축도 없었다. 두 값을 신설한다:
--   `semantic`     = 의미역 번역(능력·개념명 — 역로마자화 사후검사 부적용, 전건 low-confidence)
--   `manual-dict`  = 수기 사전 등재 표기(결정적 — provenance는 `exact-match`)
--
-- ⚠️ 수기 사전 유래 행의 provenance를 `manual`로 두지 않는다(값 집합 일관 확정): `manual`은
--    **재생성 비덮어쓰기 보호 표지**라, 사전 유래 행에 붙이면 그 다음 잡부터 사전이 그 엔티티를 다시
--    쓰지 못해 **사전 교정이 1회용**이 된다(등록 채널의 목적 자체가 소멸). 사전은 매 실행 같은 값을
--    결정적으로 재산출하므로 보호 표지가 필요 없고, 검수 큐 제외는 `exact-match`로 이미 성립한다.
-- ⚠️ 0012는 불변 장부라 CHECK 교체는 이 신규 번호에서 추가형으로 수행한다(선례 0028·0031).

ALTER TABLE glossary_entry
    DROP CONSTRAINT IF EXISTS glossary_entry_match_stage_check;
ALTER TABLE glossary_entry
    DROP CONSTRAINT IF EXISTS glossary_entry_match_stage_ck;
ALTER TABLE glossary_entry
    ADD CONSTRAINT glossary_entry_match_stage_ck CHECK (
        match_stage IN ('exact-key', 'fuzzy', 'llm-judge', 'transliteration', 'semantic', 'manual-dict')
    );
