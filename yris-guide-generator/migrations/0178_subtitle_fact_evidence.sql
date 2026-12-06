-- 0178 · subtitle 소유 · subtitle_fact.evidence — 사실이 어느 근거 축에서 나왔는가
--
-- 회차 사실은 세 축에서 온다: 모델 파생(model), 수집된 이름 표기를 대사에서 찾은 결정적 스캔
-- (scan_mention), 자막 화자 표기를 규칙으로 센 결정적 근거(scan_speaker). 셋이 한 배치에 같은 모양으로
-- 실려 종전엔 어느 사실이 어느 축에서 왔는지가 서술 문구로만 남았다 — 화자 표기 규칙을 고치거나 다시
-- 처리할 때 그 문구를 문자열로 갈라야 했고, 화자 표기 축은 문구 하나 바뀌면 판별이 끊긴다.
-- enum류는 TEXT + CHECK + 코드 검증 병행(전역 확정). 코드가 이 열에 쓰므로 코드 배포보다 먼저 적용한다.

ALTER TABLE subtitle_fact
    ADD COLUMN IF NOT EXISTS evidence TEXT NOT NULL DEFAULT 'model';

DO $$
BEGIN
    ALTER TABLE subtitle_fact
        ADD CONSTRAINT subtitle_fact_evidence_ck
        CHECK (evidence IN ('model', 'scan_mention', 'scan_speaker'));
EXCEPTION
    WHEN duplicate_object THEN NULL;
END
$$;

-- 기존 행 표시. 결정적 스캔 사실은 도입 때부터 이 고정 문구 하나로만 만들어졌고 문구가 바뀐 적이 없어
-- 판별 근거로 쓸 수 있다. 문구 안의 표기가 그 행의 이름 표기와 정확히 같을 때만 고른다 — 재처리가 옛 스캔
-- 행을 알아보는 판정과 같은 조건이라, 두 판정이 갈려 한쪽만 결정적으로 보는 행이 생기지 않는다. 이 시점
-- 이전의 스캔은 화자 표기가 붙은 줄을 통째로 훑었으므로, 여기서 scan_mention으로 표시되는 옛 행 일부는
-- 실제로는 화자 표기에서 나온 것이다 — 그 구별은 원문 없이는 되살릴 수 없고, 재처리로 사실을 다시 만들 때
-- 바로잡힌다. 모델 사실은 기본값 그대로 둔다.
UPDATE subtitle_fact
   SET evidence = 'scan_mention'
 WHERE evidence = 'model'
   AND fact_type = 'name_reveal'
   AND name_surface <> ''
   AND content = '자막이 「' || name_surface || '」 표기로 이름을 부른다';
