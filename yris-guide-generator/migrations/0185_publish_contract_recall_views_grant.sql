-- 0185 · publish(contract) 소유 · 챗봇 근거 뷰 3종의 `chatbot_api` 부여를 다시 낸다
-- (FDH-254 — SPEC-FDH-112-read-view. 0127·0136 선례: 부여만 더하는 연번.)
--
-- 0184가 계정 생성 전에 적용돼 건너뛴 부여를 다시 한다. 0184의 부여는 role 존재 조건부라, 운영에
-- 적용될 때 `chatbot_api`가 아직 없어서 NOTICE만 내고 부여 블록을 통째로 건너뛰었다(뷰·PUBLIC 실행
-- 회수는 적용됨). 계정은 그 뒤에 만들어졌다. 이미 적용된 0184는 yoyo가 다시 돌리지 않고, 기존 파일은
-- 불변 장부라(`migrations/README.md` 규약) 같은 부여 블록을 신규 연번으로 다시 낸다.
--
-- 부여 블록은 0184의 것을 그대로 옮긴다 — `contract` USAGE와 세 뷰 SELECT, 이 4개뿐이다. 원천 테이블·
-- 다른 계약 뷰·계약 함수는 주지 않고, 기본 권한도 걸지 않는다(뒤 연번의 계약 객체가 새어 나가지
-- 않게). `admin_api`·PUBLIC 회수(0136·0184)는 건드리지 않는다.
--
-- 멱등: GRANT는 이미 있으면 그대로라 같은 파일을 다시 적용해도 결과가 같다. 계정이 0184보다 먼저
-- 있던 환경(로컬·테스트)에서는 아무것도 바꾸지 않는다.
-- 계정이 없으면: 0184와 같이 부여만 건너뛰고 NOTICE를 낸다 — 계정 없는 로컬에서도 적재가 끝까지 돈다.

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 챗봇 계정에 세 뷰만(원천 테이블·다른 계약 뷰·계약 함수 미부여)
-- ══════════════════════════════════════════════════════════════════════
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'chatbot_api') THEN
        GRANT USAGE ON SCHEMA contract TO chatbot_api;
        GRANT SELECT ON contract.v_recall_chunk TO chatbot_api;
        GRANT SELECT ON contract.v_recall_glossary TO chatbot_api;
        GRANT SELECT ON contract.v_recall_anime TO chatbot_api;
    ELSE
        -- 운영에서 이 줄이 뜨면 계정이 아직 없거나 이름이 어긋난 것이다.
        RAISE NOTICE '0185: role chatbot_api 가 없어 챗봇 근거 뷰 GRANT 를 건너뛴다 — 챗봇은 근거를 읽지 못한다';
    END IF;
END $$;
