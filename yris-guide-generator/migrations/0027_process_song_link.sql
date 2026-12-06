-- 0027 · process 소유 · song_link
-- 삽입곡 외부 링크 — 곡 논리 키(삽입곡 delta 참조) · platform · **최소 식별자만**
-- (videoId/trackId + URL — 검색 응답의 나머지는 비영속, 저장 규정) · 결정론 매칭 점수 ·
-- 상태(`candidate→approved|rejected` · `manual` 수기 입력 · `removed` 재검증 사멸) · 재검증 시각 ·
-- 마커 2종. 후보 산출·재검증은 결정론 점수제 전용이며 LLM·임베딩이 관여하지 않는다.
-- enum류는 TEXT+CHECK + 코드 레이어 검증 병행(공통 타입 규약).
--
-- ⚠️ `removed`(삭제·비공개 감지) = **최소 식별자·URL 즉시 파기** 후 곡 논리 키·상태·사유·시각만
--    잔존시킨다("실패 시 삭제" 이행 — API Data 무기한 보유 0). 행을 지우지 않는 이유는
--    재수집·수기 후보 추적 때문이다. 아래 `song_link_removed_purged_ck`가 그 파기를 스키마 수준에서
--    강제한다 — 파기 누락은 약관 위반이라 코드 레이어 단독 방어로 두지 않는다.
--
-- ⚠️ `song_title`·`artist`는 **자체 수집 데이터**(삽입곡 delta 유래 곡명/아티스트)이지 검색 응답
--    사본이 아니다(`v_song_link_queue.song_title` 문면) — 저장 규정 대상 밖.

CREATE TABLE IF NOT EXISTS song_link (
    link_id           UUID PRIMARY KEY,
    anime_id          BIGINT NOT NULL,               -- yris_core.anime PK 논리 참조(4항)
    song_key          TEXT NOT NULL,                 -- 곡 논리 키(삽입곡 delta 참조)
    song_title        TEXT NOT NULL,                 -- 곡명(검수 표시 — 자체 수집 데이터)
    artist            TEXT,                          -- 아티스트(미상 NULL — fallback URL은 곡명만)
    platform          TEXT NOT NULL
                      CHECK (platform IN ('youtube', 'spotify')),
    external_id       TEXT,                          -- 최소 식별자(videoId|trackId) — removed 시 파기
    url               TEXT,                          -- 식별자 유래 URL — removed 시 파기
    match_score       NUMERIC(5,3),                  -- 결정론 매칭 점수(수기 입력 행은 NULL)
    status            TEXT NOT NULL DEFAULT 'candidate'
                      CHECK (status IN ('candidate', 'approved', 'rejected', 'manual', 'removed')),
    last_verified_at  TIMESTAMPTZ,                   -- 재검증 시각(due 판정 축 — 판정식)
    -- 재검증 실패 마커(관측 경보 축 — 조용한 방치 0). 아키텍처는 "실패 마커(만료 임박 경보)", 계약 뷰
    -- `v_song_link_queue.verify_state`의 `failed`는 "삭제·비공개 감지"로 서술이 갈린다 — 이 컬럼이
    -- 어느 쪽인지(또는 둘 다인지)는 정본이 닫아야 하고, 뷰 매핑은 그 확정을 따른다.
    verify_failed     BOOLEAN NOT NULL DEFAULT false,
    removed_reason    TEXT,                          -- 사멸 사유(식별자 파기 후 남는 근거)
    -- 플랫폼 접근 차단 강등(Spotify 401/403 지속 = 수집 스킵 + 수기 모드). 해제 = 이후 호출 성공 시 자동.
    platform_degraded BOOLEAN NOT NULL DEFAULT false,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT song_link_removed_purged_ck CHECK (
        status <> 'removed' OR (external_id IS NULL AND url IS NULL)
    )
);

-- 검수 큐 조회(`v_song_link_queue` — 작품·상태 필터).
CREATE INDEX IF NOT EXISTS song_link_anime_status
    ON song_link (anime_id, status);

-- 곡 단위 조회 + 수기 신규 적재(`song_link_confirm {anime_id, song_key, platform}` target_key).
CREATE INDEX IF NOT EXISTS song_link_song
    ON song_link (anime_id, song_key, platform);

-- due 재검증 배치 선정(플랫폼별 임계 — YouTube ≤ 30일). 사멸 행만 뺀다 — 식별자가 파기돼
-- 검증할 대상 자체가 없기 때문이다(정책 선택이 아니라 위 파기 CHECK의 귀결).
-- **기각(`rejected`) 행도 대상에 든다**: due 판정식은 `last_verified_at` 경과만 보고
-- status 술어가 없으며, 기각 행은 식별자를 보유한 채 남으므로 저장 규정의 "30일 주기 재검증 또는 삭제"가
-- 그대로 걸린다. 술어를 좁혀 기각분을 빼면 재검증도 파기도 받지 않는 보유 경로가 생긴다.
-- 남은 공백(약관이 아니라 쿼터·운영 축): 영구 기각된 후보를 언제까지 재검증하며 둘 것인가.
CREATE INDEX IF NOT EXISTS song_link_verify_due
    ON song_link (platform, last_verified_at)
    WHERE status <> 'removed';
