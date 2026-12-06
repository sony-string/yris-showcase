-- 0024 · harness 소유 · quality_review
-- 하네스 판정 영속(층×블록·닫힌 criterion findings·정지 사유 enum·루브릭 해시).
-- 판정 레코드 append(상태 머신 없음). enum류는 TEXT+CHECK + 코드 레이어 검증 병행
-- (harness.stop_reason.ensure_stop_reason·harness.quality_review.build_record).
--
-- ⚠️ 번호 정합(재조정 완료): 병렬 슬라이스가 점유하던 0003+ 대역을 통합 시 스파인 순서로 재정합했다
-- — 이 테이블은 0024(harness 소유 quality_review 하나). 소유 매핑은 migrations/README.md.
--
-- 멱등 재실행 단위 = (대상 content-addressed × 루브릭 해시). content_key(PK)가 그 키다 —
-- input_hash(target_content_id, rubric_hash). 논리 target_key(no_progress 축)와 **분리**한다
-- ("혼동 금지"): 같은 논리 키라도 회차/내용이 다르면 target_content_id가 달라 별 행으로 공존
-- (판정 소실 0 → fold 시점 signal_harness 집계 신호 보존). 루브릭 해시 변경 = 새 행(옛 채점 무효화).

CREATE TABLE IF NOT EXISTS quality_review (
    -- 멱등 단위 키 = input_hash(target_content_id, rubric_hash). 재채점 멱등의 축(문면 그대로).
    content_key       TEXT PRIMARY KEY,
    anime_id          BIGINT NOT NULL,               -- yris_core.anime PK 논리 참조(4항)
    layer             TEXT NOT NULL
                      CHECK (layer IN ('delta', 'view')),
    block             TEXT NOT NULL,                 -- 블록 타입(전 블록 러너 — 하드코딩 0)
    target_kind       TEXT NOT NULL
                      CHECK (target_kind IN ('card', 'candidate', 'view')),
    target_key        TEXT NOT NULL,                 -- 대상 **논리 키**(no_progress 축 — 멱등 축 아님)
    target_content_id TEXT NOT NULL,                 -- 대상 **content-addressed id**(멱등 축)
    episode_ordinal   INTEGER NOT NULL,              -- 회차/경계 N(감사 — 코드 스탬프)
    decision        TEXT NOT NULL
                    CHECK (decision IN ('pass', 'fail')),
    confidence      NUMERIC(4,3) NOT NULL,           -- 0~1(reliability_score 정합)

    -- 정지 사유: delta 5종 ∪ view 3종. 층별 발급 가능성은 아래 복합 CHECK + 코드 병행.
    stop_reason     TEXT NOT NULL
                    CHECK (stop_reason IN (
                        'pass', 'k_reached', 'rejected_unsafe', 'no_progress', 'round0_unsafe'
                    )),
    -- 뷰층은 안전 2종(round0_unsafe·rejected_unsafe) 발급 불가(편집 품질만,
    -- 안전은 게이트 권위). DB 레벨 이중 방어(코드 = ensure_stop_reason).
    CONSTRAINT quality_review_view_no_safety CHECK (
        layer <> 'view' OR stop_reason IN ('pass', 'k_reached', 'no_progress')
    ),

    rubric_hash     TEXT NOT NULL,                   -- 루브릭 버전(조립 프롬프트 전문+퓨샷 해시 — 무효화 축)
    rounds          INTEGER NOT NULL DEFAULT 0,      -- 수행 재생성 라운드 수
    findings        JSONB NOT NULL DEFAULT '[]'::jsonb,  -- criterion별 finding(대상·사유·근거·지적)
    -- 시각: 호출자 주입(결정적 테스트) 또는 미주입 시 now(양층 정합 — PG NOT NULL 위반 방지 FM).
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- MON-2 하네스 pass 비율(층×블록) 집계.
CREATE INDEX IF NOT EXISTS quality_review_anime_layer_block
    ON quality_review (anime_id, layer, block);

-- 루브릭 해시별 조회(홀드아웃 재채점·옛 채점 무효화 후보 산출).
CREATE INDEX IF NOT EXISTS quality_review_rubric
    ON quality_review (rubric_hash);
