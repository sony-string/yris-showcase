-- 0070 · subtitle 소유 · subtitle_absence_issue — 자막 부재 후보와 어드민의 부재 확정 장부
--
-- 존재 이유: 「그 회차 자막이 없다」는 판정을 기계가 혼자 내리지 않게 한다. 소스가 정상인데 배정
-- 파일이 0건이면 ⓐ 소스에 실제로 없거나 ⓑ 우리 매핑이 못 붙인 것이고, 둘은 사람이 소스를 보기
-- 전까지 구별되지 않는다. 종전에는 소거의 잔여로 자동 판정해 조용히 위키-only 폴백까지 갔고,
-- 어드민은 그 회차가 자막 없이 생성됐다는 사실 자체를 알 수 없었다.
--
-- 그래서 생성 구간 회차의 배정 0건은 이 표에 후보로 올라가고 잡이 선다. 사람이 확인해 확정한
-- 회차만 위키 산문으로 진행하며, 확정 사실이 여기 남아 나중에 「왜 이 회차엔 자막 근거가 없나」에
-- 답할 수 있다. 버퍼 회차는 검역 증거 공급이 목적이라 확보 실패가 정상 범위이므로 대상이 아니다.
--
-- 회차 단위 표다 — 파일 단위인 subtitle_mapping_issue와 grain도 해소 수단도 다르다(그쪽은 「어느
-- 회차인지 모르겠다」의 교정, 이쪽은 「아예 없다」의 확정).

CREATE TABLE IF NOT EXISTS subtitle_absence_issue (
    anime_id         BIGINT NOT NULL,
    source           TEXT NOT NULL,                   -- 소스 어댑터(현재 'subs')
    episode_ordinal  INTEGER NOT NULL,                -- 통산화(코드 스탬프)
    is_confirmed     BOOLEAN NOT NULL DEFAULT false,  -- 어드민 부재 확정 — 이후에만 폴백 진행
    candidate_count  INTEGER NOT NULL DEFAULT 0,      -- 그 회차를 주장하는 미확정 파일 수
    -- 확정 당시 그 회차를 주장하던 파일 집합의 지문. 나중에 파일이 새로 올라오면 지문이 달라져
    -- 확정이 낡았음을 알 수 있다 — 없으면 「그때 없었다」가 영구 면제가 되어, 자막이 실재하게 된
    -- 회차가 영영 위키만으로 생성된다.
    evidence_key     TEXT NOT NULL DEFAULT '',
    marker           TEXT NOT NULL DEFAULT '',        -- 사유(마스킹 진단 — 원문 금지)
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    confirmed_at     TIMESTAMPTZ,

    PRIMARY KEY (anime_id, source, episode_ordinal),
    -- 확정 시각은 확정 여부와 함께만 의미가 있다(감사 — 언제 누가 승인했는지의 시간 축).
    CONSTRAINT subtitle_absence_issue_confirmed_at_ck
        CHECK (confirmed_at IS NULL OR is_confirmed)
);

-- 미확정분 조회(잡 정지 판정·큐 뷰)가 지배적 접근이다.
CREATE INDEX IF NOT EXISTS subtitle_absence_issue_unconfirmed
    ON subtitle_absence_issue (anime_id, is_confirmed);
