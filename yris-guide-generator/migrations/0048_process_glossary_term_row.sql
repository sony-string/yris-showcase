-- 0048 · process 소유 · glossary_entry 엔티티 비의존 용어 행(0012 확장)
--
-- **비인물 용어의 KO 표기 축을 엔티티 민팅과 분리해 세운다**. 주제 키 규약 이행으로
-- 단서·설정 종류가 더는 엔티티로 민팅되지 않으면서, 비인물 글로서리의 입력이 능력·전투 엔티티만
-- 남았다 — 「Grand Line」류 지명·설정어의 KO 표기가 뷰마다 번역기 재량이 되어 「위대한 항로」/
-- 「그랜드 라인」으로 갈렸다. 용어 스윕은 기존재하나 산출이 검수 큐 마커에서 끝나 파이프 끝이
-- 막혀 있었다(코드 주석 자인: "스윕 후보는 entity_id 부재라 glossary_entry 백스톱이 없다").
--
-- ══════════════════════════════════════════════════════════════════════
-- 키 설계 — 예약 네임스페이스 `{anime_id}:term:{정규화 표면}`
-- ══════════════════════════════════════════════════════════════════════
-- 0012의 PK `(anime_id, entity_id)`와 `entity_id NOT NULL`은 **불변 장부**다. entity_id를 nullable로
-- 열어 용어 키를 별도 컬럼에 두는 안은 PK 교체를 요구하므로(NULL은 PK 성분이 될 수 없다) 채택하지
-- 않는다 — 기존 행·기존 소비자(계약 뷰 `v_glossary_queue`·교정 함수 target `{entity_id, lang}`·
-- gate② 렌더 입력)가 전부 이 키 위에 서 있다.
--
-- 대신 entity_id 키 공간에 **제3 계열**을 예약한다. 기존 두 계열과 가운데 성분이 겹치지 않아
-- 충돌이 원리적으로 불가능하다:
--   · 엔티티 참조 키 = `{작품ID}:{종류}:{슬러그}`   (종류 ∈ character·ability·battle·clue·setting)
--   · 주제 키       = `{작품ID}:{블록}:{주제어 슬러그}` (블록 ∈ 가이드 10블록 슬러그)
--   · **용어 행 키  = `{작품ID}:term:{정규화 표면 키}`** ← 이 마이그레이션이 예약
-- `term`은 종류 어휘에도 블록 슬러그에도 없다. 작품 네임스페이스를 유지하는 이유는-1 불변식
-- (다작품 동명 교차 오염 차단) + 계약 twin이 `(entity_id, lang)`로 색인하기 때문이다.
--
-- 정규화 표면 키는 파이썬 `pipeline.process.glossary.normalize_surface_key`(수기 사전 0044의
-- `surface_key`와 **같은 규칙**)다 — 「Red Line」과 「Red-Line」이 한 행으로 수렴한다. 유일성은
-- 기존 PK가 이미 집행하므로 신규 유니크 인덱스를 두지 않는다.
--
-- ══════════════════════════════════════════════════════════════════════
-- 소비 채널 — 실측 결과 뷰·인덱스 개정 불요
-- ══════════════════════════════════════════════════════════════════════
-- · `contract.v_glossary_queue`(0023) = `FROM glossary_entry WHERE provenance='llm-generated'` —
--   엔티티 조인이 없다. 용어 행은 그대로 검수 큐에 실린다(뷰 개정·GRANT 변경 없음).
-- · gate② 표기 일관성 교체(`materialize.gates.enforce_term_consistency`)·localize 강제 주입은
--   (surface_en → display_ko)만 읽는다 — entity_id 무관. 저장 축이 열리면 자동 탑재된다.
-- · 검수 큐 정렬 인덱스 `glossary_entry_queue (anime_id, provenance, exposure_count DESC)`가
--   용어 행도 그대로 덮는다.
--
-- ⚠️ 0012는 불변 장부라 제약 추가는 이 신규 번호에서 추가형으로 수행한다(선례 0028·0031·0034·0044).

-- ══════════════════════════════════════════════════════════════════════
-- 용어 행 불변식 — 비인물 고정 + 빈 키 금지
-- ══════════════════════════════════════════════════════════════════════
-- ⚠️ **용어 행은 절대 인물 행이 아니다**: 소비 쪽에서 이름 노출 정책·마스킹 표면 산출이
--    `is_person`으로 갈린다(`process/node` 인물 커버리지·단계 승급률·`gate①` 마스킹 표면). 용어 행이
--    인물로 새면 스포일러 축(게이팅 회귀 금지)에 표기 일관성 축이 섞여 들어간다 — 확정된 경계
--    ("인물 경로·마스킹 표면 불변")를 DB 층에서도 잠근다. 코드 레이어
--    (`glossary.build_sweep_term_entries`)가 같은 규칙을 집행하며 여기 CHECK는 그 이중 방어다.
-- ⚠️ 정규화 결과가 빈 문자열인 표면(구두점·분리자뿐)은 어떤 표면과도 대조되지 않는 유령 행이다
--    (0044 `surface_key_ck`와 같은 규칙).
ALTER TABLE glossary_entry
    DROP CONSTRAINT IF EXISTS glossary_entry_term_row_ck;
ALTER TABLE glossary_entry
    ADD CONSTRAINT glossary_entry_term_row_ck CHECK (
        entity_id NOT LIKE (anime_id::text || ':term:%')
        OR (is_person = false AND entity_id <> (anime_id::text || ':term:'))
    );
