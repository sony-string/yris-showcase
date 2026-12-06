-- 0013 · process 소유 · name_exposure_policy
-- 이름별 노출 허용 시작 회차 — 가이드·요약·recap·챗·하네스 공통 union(중앙 단일 소스).
-- 소유·상세 =. gate①·② 검사 실행은 소관(process는 데이터 생성만).
-- enum류는 TEXT+CHECK + 코드 레이어 검증 병행(공통 타입 규약).

CREATE TABLE IF NOT EXISTS name_exposure_policy (
    anime_id       BIGINT NOT NULL,           -- yris_core.anime PK 논리 참조(잠정 BIGINT)
    name_key       TEXT NOT NULL,             -- entity_id(레지스트리) 또는 표면 이름(표면 밖)
    surface        TEXT NOT NULL,             -- 프로즈 누출 검사 대상 표면
    -- NULL = sentinel(전 회차 마스킹) — 자막 부재 이름의 보수적 기본값(fail-safe).
    reveal_start   INTEGER,
    source         TEXT NOT NULL
                   CHECK (source IN ('registry', 'roster', 'subtitle', 'manual')),
    -- 레지스트리 표면 밖 이름의 보수적 즉시 자동 활성(위험 신호 ④) — 사람은 과차단 해제·교정만.
    auto_activated BOOLEAN NOT NULL DEFAULT false,
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),

    PRIMARY KEY (anime_id, name_key)
);

-- gate①·요약 게이트의 union 조회(작품별 노출 시작 회차).
CREATE INDEX IF NOT EXISTS name_exposure_policy_anime
    ON name_exposure_policy (anime_id, reveal_start);
