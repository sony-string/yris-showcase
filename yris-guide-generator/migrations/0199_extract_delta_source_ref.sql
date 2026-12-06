-- 0199 · extract 소유 · delta 원천 판·인용 문장 지문(0010 추가형)
--
-- ⚠️ 크로스 슬라이스 경위: extract 소유 두 표의 확장이지만 요구는 어드민 사실 목록(근거 문장 표시)에서
-- 나왔다. 소유는 그대로 extract다 — 이후 이 열의 의미 변경·삭제는 extract 슬라이스가 결정한다.
--
-- delta_version 원천 판 = 추출이 읽은 원천.
--   source_basis            'wiki' | 'subtitle'
--   source_revision         위키 개정 번호(source_chunk.source_revision — 개정 번호를 못 얻은 수집은 'r0')
--   source_synopsis_version 자막 줄거리 판 번호(subtitle_synopsis.version — 판은 지워지지 않는다)
-- delta_fact.cited_digest = 인용 줄들의 원문을 번호순(중복 없이)으로 줄바꿈으로 이어 붙인 UTF-8 sha256 16진.
-- 정규화하지 않는다 — 계약 뷰가 SQL로 같은 값을 다시 계산해 지금 원천과 맞댄다.
--
-- 교정·삭제·보강·수집이 쌓는 버전은 활성 버전의 원천 판과 각 사실의 지문을 그대로 이어받는다(보강으로 든
-- 새 사실·수집 곡 사실의 지문은 비어 있다).
-- ⚠️ 두 값은 묶음 해시(0062)·채점 식별자·뷰 입력 지문 어디에도 들지 않는다 — 넣으면 본문이 같은 재추출이
--    재채점·재생성을 부른다.
--
-- 기존 행은 NULL(모름 — 임의 값 채움 금지, 0010 트리거가 UPDATE를 막아 채울 수도 없다).
--
-- delta_version.source_command_id = 이 버전을 쌓은 원천 사실 명령(review_command.command_id — 고치기·회차/항목/
-- 대상 전체 삭제). 쓰는 쪽은 materialize의 명령 소화기다. 그 명령의 재소화가 대상 체인에 이 값의 판이 이미
-- 있으면 무변화 성공으로 닫는다 — 값 비교로는 같은 값의 사본·부모를 고친 뒤의 자식 고치기를 가르지 못한다.
-- 추출·보강·수집·다른 명령이 쌓는 버전은 NULL이고 이어받지 않는다(그 판을 만든 명령을 가리키는 값이라).
-- 외래 키는 두지 않는다 — 명령 표와 판 표의 수명이 다르고, 판은 지워지지 않는다.
-- ⚠️ 묶음 해시·채점 식별자·뷰 입력 지문에 넣지 않는다(위 두 값과 같은 이유).

ALTER TABLE delta_version ADD COLUMN IF NOT EXISTS source_basis TEXT;
ALTER TABLE delta_version ADD COLUMN IF NOT EXISTS source_revision TEXT;
ALTER TABLE delta_version ADD COLUMN IF NOT EXISTS source_synopsis_version INTEGER;

ALTER TABLE delta_version DROP CONSTRAINT IF EXISTS delta_version_source_ref_ck;
ALTER TABLE delta_version ADD CONSTRAINT delta_version_source_ref_ck CHECK (
       (source_basis IS NULL AND source_revision IS NULL AND source_synopsis_version IS NULL)
    OR (source_basis = 'wiki' AND source_revision IS NOT NULL AND source_synopsis_version IS NULL)
    OR (source_basis = 'subtitle' AND source_revision IS NULL
        AND source_synopsis_version IS NOT NULL AND source_synopsis_version >= 1)
);

ALTER TABLE delta_fact ADD COLUMN IF NOT EXISTS cited_digest TEXT;

ALTER TABLE delta_version ADD COLUMN IF NOT EXISTS source_command_id UUID;
