-- 0037 — 번역 캐시. 소유: (materialize).
--
-- 공백 발견 경위: localize는 "신규 문자열만 LLM"이 비용 계약인데, 캐시를 담을 테이블이
-- 0001~0035에 없어 인메모리 어댑터(프로세스 수명)가 유일한 구현이었다. 런을 넘는 재사용이 없으면
-- 같은 문자열이 잡마다 다시 번역된다 — 온디맨드 배치라 잡 경계가 곧 프로세스 경계다.
--
-- 캐시 **키는 원문 문자열**, 무효화 축은 **네임스페이스**(대상 언어|번역 모델|프롬프트 버전)다
-- (`materialize.localize.translation_namespace` — 확정 문면). 글로서리는 축이
-- 아니다: 등재 표기 교정의 반영 권위는 gate②의 결정적 교체이고, 무효화 축에 넣으면 용어 1건
-- 교정에 그 언어 전 문자열이 재번역된다.
--
-- ⚠️ PK에 원문을 직접 넣지 않고 **해시 컬럼**을 쓴다: 캐시 키는 뷰 프로즈 문자열이라 길이 상한이
-- 없는데, btree 인덱스 엔트리는 ~2704바이트에서 막힌다. 긴 문장 하나가 캐시 전체를 못 쓰게 만드는
-- 실패를 구조적으로 없앤다(원문은 진단·역참조용으로 그대로 저장).
--
-- 실패 번역은 여기 들어오지 않는다(폴백 영구 캐시 차단). 그 규율의 소유는 번역기다.

CREATE TABLE IF NOT EXISTS translation_cache (
    namespace        TEXT NOT NULL,            -- '{lang}|{model}|{prompt_version}' — 무효화 축
    source_hash      TEXT NOT NULL,            -- 원문 sha256 hex(키 — 길이 무관)
    source_text      TEXT NOT NULL,            -- gate① 통과 프로즈(원문 자막 아님 — 원문 비저장 무저촉)
    translated_text  TEXT NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (namespace, source_hash)
);
