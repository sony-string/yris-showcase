-- 0036 — process 완결도 마커(글로서리·요약 입력 해시). 소유: (process).
--
-- 공백 발견 경위: `process/node.py::exists`가 `glossary_input_hash`·`summary_input_hash`를 읽어
-- 재실행을 건너뛴다(재실행 단위 = 노드×단위 content-addressed). 그런데 0001~0035에 이 값을
-- 담을 테이블이 없었다 — 인메모리 어댑터의 dict가 유일한 보관처였다. 영속되지 않으면 프로세스가
-- 끝나는 순간 마커가 사라져 **매 증분 잡이 글로서리·요약을 전량 재생성**한다(LLM 비용이 그대로
-- 반복되고, 재생성된 요약의 version이 바뀌면 재물질화까지 연쇄한다).
--
-- 값은 노드가 산출하는 해시 문자열이고 의미 해석은 코드 소관이라 컬럼은 (종류, 값) 둘이면 족하다.
-- 종류를 TEXT+CHECK로 닫는 것은 이 레포 전역 관례다(migrations/README §규약).

CREATE TABLE IF NOT EXISTS process_input_hash (
    anime_id    BIGINT NOT NULL,               -- yris_core.anime PK 논리 참조(4항, 잠정 BIGINT)
    kind        TEXT   NOT NULL
                CHECK (kind IN ('glossary', 'summary')),  -- 완결도 축 2종
    value       TEXT   NOT NULL,               -- 노드가 산출한 입력 해시(내용 해석은 코드 소관)
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (anime_id, kind)
);
