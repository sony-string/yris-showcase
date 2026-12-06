-- 0144 · materialize 소유 · materialized_view 원천 스냅샷(EN-first 번역 원천) + 번역 판 지문 백필
--
-- 존재 이유: 두 언어 뷰가 같은 델타에서 **독립 조립**되던 구조에서는 조립 도중 판단(압축 적용·
-- 수리 채택)이 하나라도 갈리면 두 언어 게시본 내용이 달라졌다(실측 — 압축 적용 여부가 갈려 영어
-- 뷰 20장이 원문을 실은 채 굳음). 구조를 「영어로 블록 뷰를 확정하고 다른 언어는 그 확정본의
-- 번역 + 언어별 데이터 부착만」으로 바꾼다.
--
-- 번역 원천은 게시본(payload)이 될 수 없다 — 프로젝션이 엔티티 참조(entityId)를 표시명으로
-- 치환하며 파괴하므로, 게시본만으로는 다른 언어의 표시명을 다시 세울 수 없다(비가역). 그래서
-- 원어(EN) 판이 **수리까지 반영된 resolve 이전 core**와 번역 조립이 필요로 하는 부속(델타 유래
-- 신호·검역 인용 앵커·카드 지목 좌표)을 스냅샷 한 칸으로 영속한다. 번역 판·스냅샷 이전 구판은 빈
-- 객체다. 스냅샷의 수명은 판과 같다 — 되돌리기로 옛 판이 활성이 되면 번역도 그 판의 스냅샷을 읽는다.
--
-- 번역 판의 1패스 지문 백필: 판별 1패스 지문의 의미가 「선별 서명 축」에서 「원천 스냅샷 지문 축」
-- 으로 바뀐다. 구 의미론 지문을 남겨 두면 새 판별이 다른 정의끼리 비교해 전 후보가 1패스
-- 불일치로 떨어진다(분할이 비용만 남기고, 결과는 맞아서 아무도 모른다). 빈 값으로 내리면
-- 「모르는 것을 같다고 읽지 않는다」 계약대로 2패스로 직행한다 — 1회 수렴 후 새 지문이 선다.

ALTER TABLE materialized_view
    ADD COLUMN IF NOT EXISTS source_snapshot JSONB NOT NULL DEFAULT '{}'::jsonb;

-- 격리 마커 어휘 확장: source_unavailable = 번역 원천 부재(원어 판이 없거나 격리·스냅샷 이전 구판).
-- 번역 뷰가 원천 없이 독립 조립으로 새어 나가는 탈출로를 격리로 닫는다(원어 격리의 대칭형 차단).
ALTER TABLE materialized_view DROP CONSTRAINT IF EXISTS materialized_view_isolation_marker_check;
ALTER TABLE materialized_view
    ADD CONSTRAINT materialized_view_isolation_marker_check CHECK (isolation_marker IN (
        'materialize_fail', 'schema_reject', 'oversize_400kb', 'quarantine', 'translation_fail',
        'source_unavailable'
    ));

UPDATE materialized_view
   SET prefix_pass1_digest = ''
 WHERE lang <> 'en'
   AND prefix_pass1_digest <> '';

COMMENT ON COLUMN materialized_view.source_snapshot IS
    'EN-first 번역 원천(수리 반영·resolve 이전 core + 델타 신호·검역 인용·카드 지목) — 원어 판 전용, 번역 판·구판은 빈 객체';
