-- 0045 · publish 소유 · contract 스키마 확장 — 쓰기 계약 ⑤(register_manual_term)
--
-- 어드민 비인물 수기 사전 등록·교정 표면. 백킹 raw 테이블 `glossary_manual_term`은 **process
-- 소유**(0044)이며 이 파일은 그 위 계약 함수만 등재한다(DDL 비침범 — 0033 선례).
--
-- 패턴은 **즉시 upsert**다(잡 불요 — 검수 리드타임): `correct_anime_meta`(0033 ④)·`onboarding_config`
-- 등록형(0025)과 같은 계보이며, `enqueue_review_command`(명령 큐) 계보가 아니다. 근거는 소화할 파급이
-- 이 저장 시점에 없다는 것 — 사전은 **다음 글로서리 실행의 입력**이라 파이프라인이 읽어 가고(글로서리
-- 완결도 해시에 사전 내용이 들어가 재실행이 발화한다), 명령 큐를 경유하면 저장과 소화가 2단이 되면서
-- 등재가 잡 실행 전까지 아무 곳에도 반영되지 않는다.
--
-- **교정 = 같은 함수 재호출**이다(등록·교정 2행위를 한 표면으로 — 어드민이 대상 존재 여부를 먼저
-- 알아야 하는 표면 분기를 만들지 않는다). 등재 철회(삭제)는 이번 범위 밖.
--
-- ⚠️ 계약 관례상 actor_id는 필수인데 PG는 default 파라미터 뒤 non-default를 금지한다 →
--    actor_id DEFAULT NULL + 본문 NOT NULL 강제(선례 = 0023 계약 ②·0033 ④).
-- ⚠️ SECURITY DEFINER: admin-api는 raw `glossary_manual_term` GRANT가 없다(anti-corruption layer).
-- ⚠️ 충돌 대상은 **제약 이름**으로 지목한다 — 컬럼 목록 형태는 같은 이름의 함수 파라미터와 모호해져
--    실행 시 거부된다(0033 라이브 실측). 파라미터 이름은 계약이라 바꿀 수 없다.

CREATE OR REPLACE FUNCTION contract.register_manual_term(
    anime_id BIGINT,
    surface_en TEXT,
    display_ko TEXT,
    actor_id BIGINT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    now_ts TIMESTAMPTZ := now();
BEGIN
    IF actor_id IS NULL THEN
        RAISE EXCEPTION 'actor_id는 필수다(§3 — 판정자 감사)';
    END IF;
    IF surface_en IS NULL OR btrim(surface_en) = '' THEN
        RAISE EXCEPTION '등재 표면이 비었다(계약 ⑤ 검증)';
    END IF;
    IF display_ko IS NULL OR btrim(display_ko) = '' THEN
        RAISE EXCEPTION '등재 표기가 비었다(계약 ⑤ 검증): surface_en=%', surface_en;
    END IF;

    INSERT INTO glossary_manual_term (anime_id, surface_en, display_ko, actor_id,
                                      created_at, updated_at)
    VALUES (register_manual_term.anime_id, btrim(surface_en), btrim(display_ko),
            register_manual_term.actor_id, now_ts, now_ts)
    ON CONFLICT ON CONSTRAINT glossary_manual_term_pkey DO UPDATE
        SET surface_en = EXCLUDED.surface_en,   -- 원 표면도 최신 입력으로(정규화 키는 불변 — 생성 열)
            display_ko = EXCLUDED.display_ko,   -- 교정 = 재등록(사람 권위 최신값)
            actor_id = EXCLUDED.actor_id,
            updated_at = now_ts;
    RETURN true;
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 신규 표면분(0023·0033과 같은 규율: contract 스키마만, raw 미GRANT)
-- ══════════════════════════════════════════════════════════════════════
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT EXECUTE ON FUNCTION
            contract.register_manual_term(BIGINT, TEXT, TEXT, BIGINT) TO yris_admin_api;
    END IF;
END $$;
