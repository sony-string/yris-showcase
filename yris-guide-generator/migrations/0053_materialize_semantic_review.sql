-- 0053 · materialize 소유 · semantic_review — 의미 누수 LLM 자문 기록
--
-- 존재 이유: `pipeline/materialize/semantic.py`의 자문 검수는 decisions.md D-10이 「항상 산출」로
-- 못박은 산출물인데 **호출자 0·`SemanticReviewSink` 구현체 0·영속 테이블 0**이었다 — 설계 산출물이
-- 소비처 없이 떠 있었다. 이 테이블이 그 착지점이다.
--
-- ⚠️ **비차단 계약**: semantic은 **게시를 막지 않는다**. scored judge도 임계 T도 없고,
--    안전 권위는 gate①·②(결정적)다. 이 행은 어드민 검수 **신호**이지 게이팅 근거가 아니다 —
--    그래서 게시 상태 컬럼도, 해소 상태 머신도 두지 않는다(append + 같은 식별 키 덮어쓰기).
--
-- 멱등 축 = **(뷰 4튜플, 프로즈 영향 해시, 프롬프트 버전)**(semantic.review_key).
-- 전체 입력 해시가 아니다: 링크 승인·회차명 교정 같은 데이터-only 변경으로 재물질화된 뷰는 자문
-- 대상(프로즈·조립)이 불변이라 **직전 기록을 그대로 승계**하고 상위 추론 티어를 다시 부르지 않는다
-- (해시 2층 0032와 같은 축).
--
-- 실패(호출 예외)도 행으로 남는다(`failed`) — 무판정을 통과로 위장하지 않는다(조용한 성공 금지).

CREATE TABLE IF NOT EXISTS semantic_review (
    anime_id        BIGINT  NOT NULL,               -- yris_core.anime PK 논리 참조(4항)
    boundary_n      INTEGER NOT NULL,               -- 뷰 경계 회차(코드 스탬프)
    lang            TEXT    NOT NULL CHECK (lang IN ('en', 'ko')),
    block_type      TEXT    NOT NULL,               -- 가이드 10블록 enum(0016과 같은 어휘)
    prose_hash      TEXT    NOT NULL,               -- 프로즈 영향 해시(자문 대상 콘텐츠 버전 — 0032)
    prompt_version  TEXT    NOT NULL,               -- semantic 프롬프트 버전(문면 편집 = 새 자문)
    leak_suspected  BOOLEAN NOT NULL DEFAULT false, -- 누수 의심(자문 — 게시 무영향)
    note            TEXT    NOT NULL DEFAULT '',    -- 판정 요지(파생분 — 원문 유입 금지)
    failed          BOOLEAN NOT NULL DEFAULT false, -- 호출 실패·예외(마커와 함께)
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (anime_id, boundary_n, lang, block_type, prose_hash, prompt_version),
    CONSTRAINT semantic_review_block_ck CHECK (block_type IN (
        'episode-summary', 'character-graph', 'season-summary', 'clue-board', 'timeline',
        'music-releases', 'world-memo', 'battle-record', 'deduction-board', 'ability-table'
    ))
);

-- 어드민 검수 신호 조회(작품별 누수 의심·실패분 우선) + 배치 승계 판정 조회의 공통 축.
CREATE INDEX IF NOT EXISTS semantic_review_anime_flagged
    ON semantic_review (anime_id, leak_suspected, failed);
