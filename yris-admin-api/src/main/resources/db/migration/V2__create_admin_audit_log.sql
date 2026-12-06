-- ---------------------------------------------------------------------------
-- 어드민 조작 감사 로그 (FDH-147)
--
-- 어드민 쓰기 조작을 의미 단위 이벤트("누가 섹션 X를 삭제했다")로 통으로 남기는
-- 단일 테이블이다 — 기능별 이력 컬럼을 두지 않고, 서비스 계층의 공통 기록기
-- (AuditRecorder)가 조작마다 한 줄 적는다. 시작은 큐레이션 쓰기 4종이고 후속
-- 어드민 조작 스토리들이 같은 표에 호출 한 줄로 확장한다.
--
-- 배치가 yris_admin 인 것은 소속 원칙이다 — 어드민 고유 데이터는 어드민 DB 에
-- 산다. 1차 기록 대상(큐레이션)이 core DB 조작이라 조작과 기록은 어차피 서로 다른
-- DB 다: 기록은 조작 커밋이 확인된 뒤 별도 트랜잭션 best-effort 로 남고, 실패는
-- 조작을 되돌리지 않는 대신 관측 경보로 드러난다. 게시 구성 축의 원자 기록은
-- yris_core 쪽 curation_release_event 가 별도로 담보한다.
--
-- 대상 참조에 FK 를 걸지 않는다 — 대상은 어느 표든(어느 DB 든) 될 수 있고, 삭제
-- 조작의 기록이 그 삭제 대상을 참조로 붙들면 감사가 조작을 방해한다. 이름 스냅샷
-- (target_label)이 삭제·개명 후에도 사람이 읽을 표지를 남긴다.
CREATE TABLE admin_audit_log (
    id           BIGSERIAL PRIMARY KEY,
    actor_name   TEXT        NOT NULL,
    -- 조작 동사 — section.create · section.update · section.delete · release.apply …
    -- 닫힌 어휘 CHECK 를 두지 않는다: 조작이 늘 때마다 마이그레이션이 따라붙는 것을
    -- 피한다(백엔드 컨벤션 「enum 표현」과 같은 판단).
    action       TEXT        NOT NULL,
    target_type  TEXT        NOT NULL,
    target_id    BIGINT,
    target_label TEXT,
    -- 조작 요지 — 생성은 핵심 필드, 수정은 바뀐 필드의 from→to, 반영은 건수·순서.
    detail       JSONB,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

COMMENT ON TABLE admin_audit_log IS
    '어드민 조작 감사(append-only·의미 단위 이벤트). 조작 커밋 확인 후 별도 트랜잭션 best-effort 기록.';
COMMENT ON COLUMN admin_audit_log.target_label IS
    '조작 시점 대상 이름 스냅샷 — FK 없는 논리 참조라 삭제·개명 후에도 읽힌다.';
