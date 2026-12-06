-- 0035 · process 소유 · song_search_attempt — 후보 0 곡의 재검색 종료 조건
--
-- 문제: 검색 결과가 0인 곡은 **살아 있는 행(후보·승인·수기)이 없어** 수집 대상 판정에서
--   영원히 대상으로 남는다 — 매 잡이 곡당 검색 1콜을 무한정 쏘고(YouTube는 콜당 100유닛), 백오프도
--   이월도 없다. 행이 없는 상태로는 "몇 번 시도했는지"를 적을 자리 자체가 없어서 시도를 영속한다.
--
-- 축은 재검증 기한(`song_link.verify_due_at`)과 **동형**이다: 임계를 아는 주체(수집 코드)가
--   다음 시도 시각을 행에 적고, 선정은 `now >= next_attempt_at` 한 식만 본다. 다른 점은 간격이
--   지수라는 것(base × 2^(실패-1)일) — 후보 0은 시간이 갈수록 재시도 기대값이 떨어지는데 고정 간격은
--   곡 수 × 잡 수만큼 쿼터를 계속 태운다.
--
-- **정지 여부를 컬럼으로 두지 않는다**: 상한(`search_failure_limit`)은 잡 설정이고 판정은 읽는
--   시점에 비교한다. 행에 굳히면 설정 변경이 기존 곡에 닿지 않아 조용한 정책이 된다(코드 기본값 금지). 상한
--   초과 곡은 `song_link`의 수기 대기 행(`manual_pending`)으로 검수 큐에 남는다.
--
-- 저장 규정 무저촉: 이 테이블에 **검색 응답 사본이 없다**(질의 문자열·결과 제목·식별자 0). 곡 논리
--   키와 시도 횟수·시각뿐이라 최소 저장·AI 격리 경계 밖이다.

CREATE TABLE IF NOT EXISTS song_search_attempt (
    anime_id         BIGINT      NOT NULL,
    song_key         TEXT        NOT NULL,
    platform         TEXT        NOT NULL,
    -- 후보 0으로 끝난 검색 누적 횟수. 쿼터 소진·보강 실패·접근 차단은 **여기 오지 않는다**(이월이지
    -- 0 결과가 아니다 — 외부 장애가 곡을 수기 대기로 밀어내지 않게 코드가 앞에서 끊는다).
    failure_count    INTEGER     NOT NULL,
    last_attempt_at  TIMESTAMPTZ NOT NULL,
    -- 다음 시도 기한(지수 백오프). DEFAULT를 두지 않는 이유는 0030과 같다 — 기한 산출은 설정을 아는
    -- 코드의 몫이고, 누락은 조용한 기본값이 아니라 삽입 실패로 드러나야 한다(조용한 성공 금지).
    next_attempt_at  TIMESTAMPTZ NOT NULL,

    CONSTRAINT song_search_attempt_pk PRIMARY KEY (anime_id, song_key, platform),
    -- 플랫폼 어휘는 `song_link.platform`과 같은 2종(공식 API만).
    CONSTRAINT song_search_attempt_platform_ck CHECK (platform IN ('youtube', 'spotify')),
    CONSTRAINT song_search_attempt_failure_count_ck CHECK (failure_count > 0)
);

-- 수집 대상 선정 술어(`now >= next_attempt_at`)와 같은 식의 인덱스 — 곡 수 규모라 작품 단위
-- 전량 읽기가 자연스럽지만, 작품이 늘어도 선정이 축을 타게 둔다.
CREATE INDEX IF NOT EXISTS song_search_attempt_next_idx
    ON song_search_attempt (anime_id, next_attempt_at);
