-- 0030 · process 소유 · song_link 확장 — 재검증 기한·수기 대기 상태·승인 단일화
-- (0027 확장. 기존 파일은 불변 장부라 추가형 ALTER로 얹는다 — 선례 0028.)
--
-- **재검증 기한 영속**: due 판정을 "임계 경과 계산"에서 `now >= verify_due_at` 한 식으로
--   옮긴다. 계약 뷰(`v_song_link_queue.verify_state`)는 순수 SQL이라 잡 설정(TOML)의 플랫폼별
--   임계를 읽을 채널이 없다 — 임계를 아는 주체를 재검증·수집 코드 한 곳으로 좁히면 "뷰 산출과
--   재검증 대상 선정이 같은 식"이 규율이 아니라 **구조**로 보장된다.
--   생성 시각 = 첫 확인이라 `last_verified_at`도 모든 행이 보유한다(수집 API 응답 자체가 그 시점의
--   존재 확인 — 기한 없는 행은 존재하지 않는다).
-- `verify_failed` = **기한 내 확인 실패·만료 초과** 마커(약관 준수 신호·관측 경보 재료).
--   죽음(삭제·비공개) 감지는 이 마커가 아니라 `status='removed'`가 표시한다 — 같은 뷰 안의 중복 제거.
-- **승인 단일화**: 곡·플랫폼당 승인(`approved|manual`)은 최대 1행. 복수 승인은 물질화의 URL
--   선택 규칙을 요구해 결정성과 충돌하므로 부분 유니크로 구조 봉인한다(소화기는 기존 승인을 자동
--   기각한 뒤 새 승인을 확정 — 반려 이력은 행으로 잔존).
-- **수기 대기 상태**(`manual_pending`): 플랫폼 접근 차단 중 발견된 곡은 식별자·URL 없는 행으로
--   검수 큐(행 기반)에 노출한다 — 차단 이후 등장한 곡이 행 부재로 은폐되는 역설을 막는다.

-- ── 재검증 기한 컬럼 ────────────────────────────────────────────
ALTER TABLE song_link
    ADD COLUMN IF NOT EXISTS verify_due_at TIMESTAMPTZ;

-- 기존 행 백필: 기한을 모르는 행은 **즉시 due**로 둔다(보수 방향 — 다음 증분 잡이 확인한다).
-- 반대 방향(먼 미래 기한)은 미검증 보유를 만들어 저장 규정 위반으로 간다.
UPDATE song_link SET verify_due_at = now() WHERE verify_due_at IS NULL;
UPDATE song_link SET last_verified_at = now() WHERE last_verified_at IS NULL;

-- 기한·확인 시각 없는 행을 만들 수 없게 봉인한다("기한 없는 행은 존재하지 않는다").
-- DEFAULT를 두지 않는 이유: 기한 산출은 플랫폼별 임계를 아는 코드의 몫이고, 누락은 조용한
-- 기본값이 아니라 삽입 실패로 드러나야 한다(조용한 성공 금지).
ALTER TABLE song_link
    ALTER COLUMN verify_due_at SET NOT NULL;
ALTER TABLE song_link
    ALTER COLUMN last_verified_at SET NOT NULL;

-- ── 상태 어휘 확장(6종) ────────────────────────────────────────
-- 0027의 인라인 CHECK(PG 자동 명명 `song_link_status_check`)를 이름 있는 제약으로 교체한다.
ALTER TABLE song_link
    DROP CONSTRAINT IF EXISTS song_link_status_check;
ALTER TABLE song_link
    DROP CONSTRAINT IF EXISTS song_link_status_ck;
ALTER TABLE song_link
    ADD CONSTRAINT song_link_status_ck CHECK (
        status IN ('candidate', 'approved', 'rejected', 'manual', 'manual_pending', 'removed')
    );

-- 수기 대기 행은 **식별자·URL·점수를 갖지 않는다**(아직 아무것도 매칭하지 않은 작업 항목이다).
-- 0027의 `song_link_removed_purged_ck`와 같은 성격의 fail-closed 봉인이다.
ALTER TABLE song_link
    DROP CONSTRAINT IF EXISTS song_link_pending_empty_ck;
ALTER TABLE song_link
    ADD CONSTRAINT song_link_pending_empty_ck CHECK (
        status <> 'manual_pending'
        OR (external_id IS NULL AND url IS NULL AND match_score IS NULL)
    );

-- ── 승인 단일화(부분 유니크) ───────────────────────────────────
-- ⚠️ 0027의 `removed_reason`은 여기서 **상태 사유**로 의미를 넓힌다: 자동 기각된 옛 승인 행이
--    사유 '대체됨'을 남긴다("반려 이력 잔존"). 컬럼 추가 없이 기존 자유 서식 칸을 쓰는 것이
--    검수 뷰 컬럼 계약(사유 컬럼 없음)을 건드리지 않는 유일한 길이다.
-- 곡·플랫폼당 게시 자격 행은 1개뿐이다 — 물질화가 "유일 승인 행"만 소비하면 URL 선택 규칙 자체가
-- 필요 없다. 소화기가 기존 승인을 자동 기각한 뒤 확정하므로 이 인덱스는 그 규칙의 구조적 봉인이다.
CREATE UNIQUE INDEX IF NOT EXISTS song_link_approved_unique
    ON song_link (anime_id, song_key, platform)
    WHERE status IN ('approved', 'manual');

-- ── due 배치 선정 인덱스 ────────────────────────────────────────
-- 판정 축이 `last_verified_at` 경과에서 `verify_due_at` 기한으로 바뀌었다. 술어는 **식별자 유무**다:
-- 확인할 대상이 있는 행만 든다(사멸·수기 대기는 파기·미매칭이라 자연히 빠진다). **기각 행은 식별자를
-- 쥔 한 그대로 대상**이다 — 저장 규정의 "30일 주기 재검증 또는 삭제"가 걸린다(0027 due 인덱스와 같은 근거).
-- 상태 열거로 좁히면 식별자 없는 기각 행(수기 대기 해소분)이 그물을 빠져나가 영원히 due로 남는다.
CREATE INDEX IF NOT EXISTS song_link_verify_due_at
    ON song_link (verify_due_at)
    WHERE external_id IS NOT NULL;

-- 옛 판정 축 인덱스는 제거한다 — 두 인덱스가 공존하면 "어느 쪽이 due 축인가"가 다시 모호해진다
-- (0027이 만든 것을 여기서 걷어내는 것은 같은 슬라이스 소유물의 축 교체다).
DROP INDEX IF EXISTS song_link_verify_due;
