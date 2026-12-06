-- 0191 · subtitle 소유 · `subtitle_synopsis`·`subtitle_synopsis_sentence` — 자막 줄거리(파생 서술)
--
-- 자막 사용 작품의 자막 원천 회차(위키 줄거리가 예고문뿐이거나 빈 회차)는 추출 입력을 그 회차 자막에서
-- 만든 영어 줄거리로 받는다. 줄거리 단계가 회차마다 한 번 만들고, 문장마다 근거 자막 줄 번호를 달고,
-- 코드 검사와 다른 회사 모델의 독립 검증을 거친 문장만 accepted로 남긴다. 이 두 표가 그 결과다.
--
-- ⚠️ **원문 비저장**(파생 사실과 같은 규율): 자막 줄 텍스트는 어디에도 없다. 남는 것은 영어 파생 서술,
--    자막 줄 번호(파이프라인 좌표), 이름표의 이름 표기(파생 사실의 이름 표면과 같은 범주), 다이제스트,
--    사유 코드뿐이다. 공식 회차 개요도 저장하지 않는다(실행 때 참고 입력으로만 받고 다이제스트만 남긴다).
-- ⚠️ **추가 전용 판(version)**: 회차 안 시도마다 새 판이다. 활성 판(is_active)은 accepted 중 지금 읽는 것
--    하나뿐이고(부분 유일 색인), 한 번 만든 활성 판은 고정이다 — 프롬프트·규칙이 바뀌어도 다시 만들지
--    않는다(그 회차의 delta가 그 판에서 나온다). 재생성은 새 판 + 활성 전환으로만 한다.
-- ⚠️ 격리 판(isolated)도 남긴다 — 무엇이 걸렸는지(사유·버린 문장·검증 판정)가 파일럿 검수와 규칙 보정의
--    재료다. 같은 입력 해시로 거듭 실패하면 attempt_count가 늘고, 상한을 넘으면 콜 없이 격리한다.
-- ⚠️ 버린 문장(dropped)도 남긴다. 저장소가 가나·한자 16자 이상 연속을 담은 값을 거부하므로(코드),
--    원문 대사를 옮겨 적은 문장이 버린 문장으로 새어 들어오지 않는다.
-- ⚠️ basis_decided_at: 이 줄거리를 만들 때의 회차 원천 판정 시각(0189 decided_at). 축 소급 정리로 판정이
--    지워지고 같은 좌표에 다른 회차가 다시 판정되면 시각이 갈려, 읽는 쪽이 낡은 판을 가려낼 수 있다.
-- 코드가 이 표에 쓰므로 코드 배포보다 먼저 적용한다.

CREATE TABLE IF NOT EXISTS subtitle_synopsis (
    anime_id                BIGINT      NOT NULL,
    episode_ordinal         INTEGER     NOT NULL,              -- 통산 회차(코드 스탬프)
    version                 INTEGER     NOT NULL,              -- 회차 안 시도 순번(1부터, 추가 전용)
    status                  TEXT        NOT NULL,              -- accepted | isolated
    is_active               BOOLEAN     NOT NULL DEFAULT false,  -- accepted 중 지금 읽는 판(회차당 최대 1)
    isolation_reason        TEXT,                              -- 격리 사유(아래 CHECK)
    input_hash              TEXT        NOT NULL,              -- 입력 성분 해시(재지출 방지 축)
    attempt_count           INTEGER     NOT NULL DEFAULT 1,    -- 같은 입력 해시로 시도한 횟수
    track                   TEXT,                              -- 사용 트랙(자막을 못 받은 격리는 NULL)
    subtitle_digest         TEXT,                              -- 파싱된 줄 목록의 sha256(원문 아님)
    line_count              INTEGER     NOT NULL DEFAULT 0,
    cut_line                INTEGER,                           -- 입력에서 뺀 꼬리의 첫 줄(엔딩 뒤·예고 중 이른 쪽)
    ending_source           TEXT,                              -- 엔딩을 잡은 방식(줄 목록·큐 시각, 못 잡으면 NULL)
    preview_start           INTEGER,                           -- 예고 첫 줄
    recap_lines             INTEGER[]   NOT NULL DEFAULT '{}', -- 오프닝 앞 복습으로 뺀 줄
    opaque_speakers         INTEGER     NOT NULL DEFAULT 0,    -- 불투명 화자 표지(Voice k) 수
    name_table              JSONB       NOT NULL DEFAULT '[]', -- 이름표(이름 표기만 — 영문·원어·첫 회차·출처)
    overview_digest         TEXT,                              -- 참고 개요 다이제스트(개요 본문은 저장 안 함)
    basis_decided_at        TIMESTAMPTZ,                       -- 이 판을 만든 회차 원천 판정의 시각
    model                   TEXT        NOT NULL,              -- 줄거리·재작성 모델
    prompt_version          TEXT        NOT NULL,              -- 줄거리 문면 버전(콘텐츠 해시)
    rewrite_prompt_version  TEXT        NOT NULL,              -- 재작성 문면 버전
    verifier_model          TEXT        NOT NULL,              -- 문장 검증 모델
    verifier_prompt_version TEXT        NOT NULL,              -- 검증 문면 버전
    rule_version            TEXT        NOT NULL,              -- 입력 조립·이름표·검사 규칙 상수
    rewrite_rounds          INTEGER     NOT NULL DEFAULT 0,    -- 실제로 돈 재작성 라운드 수
    stats                   JSONB       NOT NULL DEFAULT '{}', -- 사유 코드별 폐기·검증 부정 수 등(수치만)
    generated_trace_id      TEXT,                              -- 만든 런의 trace(감사)
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (anime_id, episode_ordinal, version),
    CONSTRAINT subtitle_synopsis_status_ck CHECK (status IN ('accepted', 'isolated')),
    CONSTRAINT subtitle_synopsis_reason_ck CHECK (
        isolation_reason IN (
            'subtitle_missing', 'subtitle_fetch_failed', 'synopsis_call_failed',
            'verifier_unavailable', 'too_few_sentences'
        )
    ),
    -- 격리 ⇔ 사유. 사유 없는 격리·사유 달린 accepted는 판정 규칙 밖에서 쓴 행이다.
    CONSTRAINT subtitle_synopsis_isolation_pair_ck CHECK ((status = 'isolated') = (isolation_reason IS NOT NULL)),
    CONSTRAINT subtitle_synopsis_active_ck CHECK (NOT is_active OR status = 'accepted'),
    -- accepted 판은 어떤 자막에서 나왔는지를 반드시 안다(재현·감사의 축).
    CONSTRAINT subtitle_synopsis_accepted_source_ck CHECK (
        status <> 'accepted' OR (track IS NOT NULL AND subtitle_digest IS NOT NULL)
    ),
    CONSTRAINT subtitle_synopsis_track_ck CHECK (track IN ('sdh', 'cc', 'plain')),
    CONSTRAINT subtitle_synopsis_ending_source_ck CHECK (ending_source IN ('lines', 'timing')),
    CONSTRAINT subtitle_synopsis_counts_ck CHECK (
        version >= 1 AND attempt_count >= 1 AND line_count >= 0 AND opaque_speakers >= 0
        AND rewrite_rounds >= 0
    )
);

CREATE UNIQUE INDEX IF NOT EXISTS subtitle_synopsis_active
    ON subtitle_synopsis (anime_id, episode_ordinal) WHERE is_active;

CREATE TABLE IF NOT EXISTS subtitle_synopsis_sentence (
    anime_id         BIGINT    NOT NULL,
    episode_ordinal  INTEGER   NOT NULL,
    version          INTEGER   NOT NULL,
    seq              INTEGER   NOT NULL,                -- 판 안 문장 순번(시간순, 1부터)
    text             TEXT      NOT NULL,                -- 영어 파생 서술(원문·대사 번역 아님)
    line_anchors     INTEGER[] NOT NULL,                -- 근거 자막 줄 번호(파이프라인 좌표)
    state            TEXT      NOT NULL,                -- accepted | dropped
    rewritten        BOOLEAN   NOT NULL DEFAULT false,  -- 재작성을 거친 문장인가
    defects          TEXT[]    NOT NULL DEFAULT '{}',   -- 마지막으로 걸린 사유 코드(코드 검사·검증)
    verdict          TEXT,                              -- 독립 검증 판정(검증 전에 버린 문장은 NULL)
    verifier_reason  TEXT,                              -- 검증 사유(영어, 원문 조각 잘라 냄)
    PRIMARY KEY (anime_id, episode_ordinal, version, seq),
    FOREIGN KEY (anime_id, episode_ordinal, version)
        REFERENCES subtitle_synopsis (anime_id, episode_ordinal, version) ON DELETE CASCADE,
    CONSTRAINT subtitle_synopsis_sentence_state_ck CHECK (state IN ('accepted', 'dropped')),
    CONSTRAINT subtitle_synopsis_sentence_verdict_ck CHECK (verdict IN ('supported', 'unsupported')),
    -- accepted 문장은 근거 줄이 있고 검증을 통과했다(검증 안 된 서술은 읽는 쪽에 나가지 않는다). 판정
    -- 비교는 NULL을 거짓으로 읽어야 한다 — `verdict = 'supported'`는 NULL에서 NULL이라 CHECK를 통과한다.
    CONSTRAINT subtitle_synopsis_sentence_accepted_ck CHECK (
        state <> 'accepted'
        OR (cardinality(line_anchors) > 0 AND verdict IS NOT DISTINCT FROM 'supported')
    ),
    CONSTRAINT subtitle_synopsis_sentence_seq_ck CHECK (seq >= 1)
);
