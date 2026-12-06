-- 0075 · subtitle 소유 · subtitle_source_entry 신설 + subtitle_absence_issue 진입 엔트리 컬럼
--
-- 존재 이유: 자막 소스의 엔트리 해소가 **잡 실행 중에만 존재**한다. 페처는 등록된 AniList id로
-- 엔트리를 찾아 파일 목록을 모으고, 잡이 끝나면 그 대응은 사라진다. 그런데 부재 확인·매핑 교정은
-- 소스를 눈으로 봐야 끝나는 판단이라, 대응이 남지 않으면 어드민은 확정할 때마다 작품 이름으로
-- 소스를 다시 뒤진다 — 확인 흐름이 표준 동선에 들어온 이상 매 확정마다 그 왕복이 낀다.
--
-- 그래서 발견 시점의 대응을 남기고 재발견마다 갱신한다(엔트리가 늘거나 링크가 바뀌는 것이 반영돼야
-- 링크가 낡지 않는다). 식별자·링크·이름은 메타데이터라 원문 비저장 무저촉이다("링크만" 허용).
--
-- 엔트리 식별자는 매핑 행·교정 명령이 이미 쓰는 `entry` 값 그대로다. 소스측 숫자 id를 따로 키로
-- 세우지 않는다 — 같은 엔트리가 두 축으로 불리면 교정 명령의 키와 링크의 키가 갈린다.

CREATE TABLE IF NOT EXISTS subtitle_source_entry (
    anime_id      BIGINT NOT NULL,
    source        TEXT NOT NULL,                  -- 소스 어댑터(현재 'subs')
    entry         TEXT NOT NULL,                  -- 엔트리 식별자 겸 표시명(매핑 행과 같은 키)
    entry_url     TEXT NOT NULL,                  -- 진입 링크(메타데이터 — 원문 비저장 무저촉)
    -- 이 엔트리가 대응하는 시즌(NULL = 미상). 엔트리는 시즌 단위 폴더라 회차마다 열 곳이 갈린다.
    season        INTEGER,
    -- 발견 시점의 자막 파일 수. 엔트리가 비었는지·늘었는지를 링크를 열지 않고도 알 수 있다.
    file_count    INTEGER NOT NULL DEFAULT 0,
    -- 최초 발견은 보존하고 재발견은 갱신한다(언제부터 이 대응을 알고 있었는가의 감사 축).
    first_seen_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_seen_at  TIMESTAMPTZ NOT NULL DEFAULT now(),

    PRIMARY KEY (anime_id, source, entry)
);

-- 작품 단위 조회(큐 표면 조인·어드민 화면)가 지배적 접근이다.
CREATE INDEX IF NOT EXISTS subtitle_source_entry_by_anime
    ON subtitle_source_entry (anime_id, source);

-- ══════════════════════════════════════════════════════════════════════
-- subtitle_absence_issue — 그 회차를 확인하려면 열어야 할 엔트리
-- ══════════════════════════════════════════════════════════════════════
-- 0070은 불변 장부라 고치지 않고 추가형으로 얹는다. 부재는 파일이 아니라 회차의 성질이라 걸 링크가
-- 자동으로 특정되지 않는데(엔트리는 시즌 폴더 단위다), 회차의 시즌을 알면 볼 폴더는 정해진다.
-- 그 판정은 축을 읽는 코드가 내려 이 컬럼에 적는다 — 뷰에서 다시 계산하면 판정이 두 벌이 된다.
-- 빈 문자열 = 특정 불가(시즌 미상·그 시즌 엔트리 부재). 엉뚱한 시즌 폴더로 보내느니 링크를 비운다.
ALTER TABLE subtitle_absence_issue
    ADD COLUMN IF NOT EXISTS entry TEXT NOT NULL DEFAULT '';
