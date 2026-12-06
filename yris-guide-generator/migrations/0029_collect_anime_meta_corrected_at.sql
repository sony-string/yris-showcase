-- 0029 · collect 소유 · anime_meta 교정 마커 = 마지막 교정 시각(0026 확장)
-- 교정 마커의 소화 상태를 열거값(`pending`)에서 **마지막 교정 시각**으로 바꾼다.
--
-- 근거: 잡 종료 시 무조건 클리어는 **소화 중 도착한 신규 교정의 마커까지** 지워 조용한
-- 유실을 만든다. 클리어가 "내가 읽은 그 교정"만 지우려면 판별값이 필요하고, 그 판별값이 교정
-- 시각이다 — 잡이 시작 시 읽은 시각과 현재 값이 일치할 때만 클리어한다(compare-and-clear).
-- 불일치 = 소화 중 새 교정 도착 → 마커 잔존 → 다음 잡 재처리(유실 구조적 차단).
-- 같은 대상의 연속 교정이 값을 덮는 것은 파급 반경이 동일해 무손실이다.
--
-- 기존 0026은 **불변 장부**라 수정하지 않고 추가형 ALTER로 얹는다(선례 0028). 재적용 멱등은
-- `ADD COLUMN IF NOT EXISTS` + `DROP CONSTRAINT IF EXISTS` → `ADD CONSTRAINT`로 확보한다.
--
-- ⚠️ 백필값은 `updated_at`이다 — 계약 ④(즉시 UPDATE)가 남긴 마지막 쓰기 시각이라 미소화 마커의
--    교정 시각에 가장 근접한 근사다. 근사가 실제보다 이르면 클리어가 **실패**해 다음 잡이 다시
--    처리한다(실패 방향 = 재처리 = 안전). 반대 방향(유실)이 되는 백필은 두지 않는다.

-- ── 작품 축 ──────────────────────────────────────────────────────────
ALTER TABLE anime_meta
    ADD COLUMN IF NOT EXISTS corrected_at TIMESTAMPTZ;

UPDATE anime_meta
   SET corrected_at = updated_at
 WHERE correction_field IS NOT NULL AND corrected_at IS NULL;

-- 옛 축(상태 열거)에 걸린 부분 인덱스·제약을 먼저 떼어야 컬럼을 지울 수 있다.
DROP INDEX IF EXISTS anime_meta_correction_pending;
ALTER TABLE anime_meta
    DROP CONSTRAINT IF EXISTS anime_meta_correction_marker_ck;
ALTER TABLE anime_meta
    DROP COLUMN IF EXISTS correction_state;

-- 마커 두 컬럼은 함께 존재하거나 함께 비어 있다(클리어 = 둘 다 NULL) — 축만 시각으로 바뀐다.
ALTER TABLE anime_meta
    ADD CONSTRAINT anime_meta_correction_marker_ck CHECK (
        (correction_field IS NULL) = (corrected_at IS NULL)
    );

-- 교정 마커 감지(증분 잡 — 미소화 마커 보유 작품 산출).
CREATE INDEX IF NOT EXISTS anime_meta_correction_pending
    ON anime_meta (anime_id)
    WHERE corrected_at IS NOT NULL;

-- ── 회차 축 ──────────────────────────────────────────────────────────
ALTER TABLE anime_meta_episode
    ADD COLUMN IF NOT EXISTS corrected_at TIMESTAMPTZ;

UPDATE anime_meta_episode
   SET corrected_at = updated_at
 WHERE correction_field IS NOT NULL AND corrected_at IS NULL;

DROP INDEX IF EXISTS anime_meta_episode_correction_pending;
ALTER TABLE anime_meta_episode
    DROP CONSTRAINT IF EXISTS anime_meta_episode_correction_marker_ck;
ALTER TABLE anime_meta_episode
    DROP COLUMN IF EXISTS correction_state;

ALTER TABLE anime_meta_episode
    ADD CONSTRAINT anime_meta_episode_correction_marker_ck CHECK (
        (correction_field IS NULL) = (corrected_at IS NULL)
    );

CREATE INDEX IF NOT EXISTS anime_meta_episode_correction_pending
    ON anime_meta_episode (anime_id, episode_ordinal)
    WHERE corrected_at IS NOT NULL;
