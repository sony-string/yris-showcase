-- 0194 · publish(contract) 소유 · `chatbot_api`에 `public` 스키마 USAGE를 준다
-- (FDH-254 — SPEC-FDH-112-read-view. 운영 사고 yris-chatbot-api#10. 0185 선례: 부여만 더하는 연번.)
--
-- 왜: 운영 `yris_guide_gen`의 `public` 스키마는 RDS 마스터 `yris_master` 소유이고 PUBLIC에 USAGE가
-- 없다(nspacl = `{yris_master=UC/yris_master,guide_gen=UC/yris_master}`). 기본 PG(로컬·CI)는 PUBLIC에
-- USAGE가 있어 이 차이가 시험에서 드러나지 않는다. pgvector 확장은 `public`에 있다. USAGE가 없으면 PG는
-- search_path의 `public`을 조용히 건너뛰므로, 챗봇의 `embedding <=> %s::vector`가 42704
-- (`type "vector" does not exist`)로 실패한다. 근거 뷰는 guide_gen 소유 `contract`에 있어 0184·0185
-- 부여로 읽히지만, 형변환 대상 타입 `vector`는 이름을 찾지 못한다.
--
-- 마스터 선행 단계(수동): 이 파일을 적용하는 계정(guide_gen = yoyo)이 `public` USAGE를 WITH GRANT
-- OPTION으로 가져야 한다. 운영은 2026-10-07 마스터가 줬다:
--   GRANT USAGE ON SCHEMA public TO guide_gen WITH GRANT OPTION;
-- 이 단계가 없으면 아래 GRANT는 오류 없이 WARNING 01007(no privileges were granted)만 내고, yoyo는
-- 적용으로 기록한다. 그래서 부여 뒤 실제 권한을 다시 묻고, 없으면 빠진 마스터 단계를 WARNING으로
-- 남긴다(서버 로그 기본 수준이 WARNING이라 RDS 로그에 남는다). 예외는 내지 않는다 — 마이그레이션이
-- 실패하면 모든 파이프라인 잡이 시작하지 못한다.
--
-- 범위: `public` USAGE 하나뿐이다. USAGE는 이름 찾기만 연다 — `public`의 원천 테이블은 SELECT 권한이
-- 없어 여전히 읽지 못한다(read-view 케이스 22 원천 거부 유지). 테이블 SELECT·기본 권한·다른 계정은
-- 건드리지 않는다(SD-22 — 챗봇 DB 작업은 `chatbot_api`만).
--
-- 멱등: GRANT는 이미 있으면 그대로라 다시 적용해도 결과가 같다. 운영은 마스터가 같은 부여를 이미
-- 했으므로 받는 권한은 그대로다(부여자가 guide_gen인 같은 USAGE 항목이 ACL에 하나 더 생길 뿐이다).
-- 계정이 없으면: 0185와 같이 부여만 건너뛰고 NOTICE를 낸다 — 계정 없는 로컬에서도 적재가 끝까지 돈다.

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 챗봇 계정에 `public` USAGE만(테이블 SELECT·기본 권한·다른 계정 미부여)
-- ══════════════════════════════════════════════════════════════════════
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'chatbot_api') THEN
        GRANT USAGE ON SCHEMA public TO chatbot_api;
        IF NOT has_schema_privilege('chatbot_api', 'public', 'USAGE') THEN
            -- 적용 계정에 grant option이 없어 위 GRANT가 WARNING만 내고 지나간 경우다.
            RAISE WARNING '0194: chatbot_api 에 public USAGE 가 없다 — 마스터가 GRANT USAGE ON SCHEMA public TO <적용 계정> WITH GRANT OPTION 을 먼저 해야 한다(없으면 챗봇 ::vector 가 42704)';
        END IF;
    ELSE
        -- 운영에서 이 줄이 뜨면 계정이 아직 없거나 이름이 어긋난 것이다.
        RAISE NOTICE '0194: role chatbot_api 가 없어 public USAGE GRANT 를 건너뛴다 — 챗봇은 vector 타입을 찾지 못한다';
    END IF;
END $$;
