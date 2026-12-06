-- ---------------------------------------------------------------------------
-- 닉네임 AI 판정 점수와 어드민 검토 상태 — 어드민 「닉네임 검토」 목록의 원천
--
-- 한 행 = 한 회원의 「지금 닉네임」에 대한 AI 판정 한 건. 이력이 아니다.
--   - core-api: 회원이 닉네임을 실제로 바꿔 저장할 때, AI 판정이 돌아 통과했으면
--     같은 쓰기 트랜잭션에서 이 행을 새 점수로 덮어쓰고 status 를 UNREVIEWED 로
--     되돌린다(reviewed_* 는 비운다). AI 판정이 돌지 않은 저장(꺼짐·키 없음)이면
--     옛 점수가 새 닉네임에 붙지 않게 행을 지운다.
--   - admin-api: 「문제없음 확인」은 status 를 REVIEWED 로, reviewed_via 를
--     CONFIRM 으로 바꾼다. 어드민이 닉네임을 바꾸면 같은 트랜잭션에서 REVIEWED
--     / NICKNAME_CHANGE 로 바꾼다(점수는 옛 닉네임 것이라 nickname 칸에 남는다).
--
-- nickname     : 점수가 매겨진 닉네임. 어드민 변경 뒤에는 지금 닉네임과 다를 수
--   있다. 확인 요청은 이 값이 화면이 본 값과 같을 때만 받는다(그 사이 회원이
--   바꿨으면 거절).
-- 점수 셋       : Decisions API predicate 확률(0~1). 저장된 닉네임은 판정을
--   통과한 것이라 셋 다 기준값 미만이고, refusal 은 차단이라 여기 오지 않는다.
-- max_score    : 목록의 기본 정렬 키(셋 중 최댓값). 생성 칼럼이라 쓰는 쪽이
--   따로 맞출 일이 없다.
-- *_threshold  : 판정 당시 질문별 기준값 셋(부적절·정치·사칭) — 기준값을 바꾼
--   뒤에도 그때 질문마다 몇에 통과했는지 남긴다. 어드민 검토 화면이 점수 칸마다
--   자기 질문의 기준값으로 색을 정한다(ARCH-FDH-327 LD-4).
--
-- 서버가 발급한 이름(가입)은 판정하지 않으므로 행이 없다. 이 표가 생기기 전에
-- 저장된 닉네임도 행이 없다 — 검토 목록에 나오지 않는다.
--
-- 권한: admin-api(역할 admin_api)가 이 표를 읽고 검토 칸을 바꾼다 — SELECT·UPDATE 만.
--   INSERT·DELETE 는 core-api 몫이라 주지 않는다. 역할이 없는 로컬·테스트 DB 에서는
--   건너뛴다(SD-21).
--
-- 되돌림 SQL: db/rollback/V27__rollback.sql
-- ---------------------------------------------------------------------------

CREATE TABLE nickname_ai_review
(
    user_profile_id         BIGINT                   NOT NULL PRIMARY KEY,
    nickname                VARCHAR(50)              NOT NULL,
    inappropriate           NUMERIC(5, 4)            NOT NULL,
    political               NUMERIC(5, 4)            NOT NULL,
    impersonation           NUMERIC(5, 4)            NOT NULL,
    max_score               NUMERIC(5, 4) GENERATED ALWAYS AS (GREATEST(inappropriate, political, impersonation)) STORED,
    inappropriate_threshold NUMERIC(4, 3)            NOT NULL,
    political_threshold     NUMERIC(4, 3)            NOT NULL,
    impersonation_threshold NUMERIC(4, 3)            NOT NULL,
    judged_at               TIMESTAMP WITH TIME ZONE NOT NULL,
    status                  VARCHAR(16)              NOT NULL,
    reviewed_at             TIMESTAMP WITH TIME ZONE,
    reviewed_by             VARCHAR(100),
    reviewed_via            VARCHAR(16),
    CONSTRAINT fk_nickname_ai_review_profile
        FOREIGN KEY (user_profile_id) REFERENCES user_profiles (id) ON DELETE CASCADE,
    CONSTRAINT ck_nickname_ai_review_scores
        CHECK (inappropriate BETWEEN 0 AND 1 AND political BETWEEN 0 AND 1 AND impersonation BETWEEN 0 AND 1),
    CONSTRAINT ck_nickname_ai_review_thresholds
        CHECK (inappropriate_threshold BETWEEN 0 AND 1 AND political_threshold BETWEEN 0 AND 1
            AND impersonation_threshold BETWEEN 0 AND 1),
    CONSTRAINT ck_nickname_ai_review_status
        CHECK (status IN ('UNREVIEWED', 'REVIEWED')),
    CONSTRAINT ck_nickname_ai_review_via
        CHECK (reviewed_via IS NULL OR reviewed_via IN ('CONFIRM', 'NICKNAME_CHANGE')),
    -- 미확인이면 검토 칸 셋이 모두 비고, 확인됨이면 모두 찬다.
    CONSTRAINT ck_nickname_ai_review_reviewed
        CHECK ((status = 'UNREVIEWED') = (reviewed_at IS NULL)
            AND (reviewed_at IS NULL) = (reviewed_by IS NULL)
            AND (reviewed_at IS NULL) = (reviewed_via IS NULL))
);

-- 목록 기본 질의: status 로 거르고 max_score 높은 순, 같으면 최근 판정 순.
CREATE INDEX ix_nickname_ai_review_queue
    ON nickname_ai_review (status, max_score DESC, judged_at DESC);

COMMENT ON TABLE nickname_ai_review IS '회원의 지금 닉네임에 대한 AI 판정 점수와 어드민 검토 상태 — 한 회원 한 행';
COMMENT ON COLUMN nickname_ai_review.nickname IS '점수가 매겨진 닉네임 — 어드민 변경 뒤에는 지금 닉네임과 다를 수 있다';
COMMENT ON COLUMN nickname_ai_review.max_score IS '세 점수 중 최댓값 — 검토 목록의 정렬 키';
COMMENT ON COLUMN nickname_ai_review.reviewed_via IS 'CONFIRM(문제없음 확인) 또는 NICKNAME_CHANGE(어드민 닉네임 변경)';

-- 어드민 서버의 읽기·검토 권한. 역할이 없는 로컬·테스트에서는 건너뛴다.
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'admin_api') THEN
        GRANT SELECT, UPDATE ON nickname_ai_review TO admin_api;
    ELSE
        RAISE NOTICE 'role admin_api 가 없어 닉네임 검토 표 GRANT 를 건너뛴다';
    END IF;
END $$;
