-- 0092 · collect 소유(자산 컬럼) + publish 소유(계약 표면) · 곡 설명 — 사람이 채우는 산문 슬롯
--
-- 존재 이유: 06 블록의 설명 계열 슬롯은 지금까지 빈 문자열 고정이었다. 수집 원천(위키 음악 표)이
-- (곡명·가수·회차 범위)만 주고 곡 해설은 어디에도 없기 때문인데, 그렇다고 값이 생길 경로가 있었던
-- 것도 아니다: 등재 계약(⑥)에 설명 인자가 없고 자산 표에 컬럼도 없어, 설계 서술상 "사람 보강"이던
-- 값이 실제로는 어느 표면으로도 들어올 수 없었다. 이 파일이 그 표면을 연다.
--
-- ⚠️ **원문 1본 + 입력 언어 태그**다(언어별 컬럼을 두지 않는다). 어드민은 자기 언어로 한 번 쓰고,
--    뷰 물질화가 언어별로 고른다 — 뷰 언어 = 입력 언어면 원문 그대로, 다르면 번역 경로를 탄다.
--    언어별 컬럼을 두면 두 본이 서로 어긋나는 상태(한쪽만 교정된 설명)가 표에서 표현 가능해지고,
--    그것을 다시 맞추는 규율이 어디에도 없다.
-- ⚠️ **감사 축을 따로 둔다**(`description_actor_id`·`description_updated_at`). 행의 `actor_id`·
--    `updated_at`은 「이 곡을 마지막으로 등재·교정한 사람과 시각」이라 0047·0082가 그 의미로 쓰고
--    있다 — 설명만 고친 사람이 그 자리를 덮으면 곡 정체(곡명·종류·범위)를 누가 세웠는지가 사라진다.
-- ⚠️ **설명은 카탈로그 축이 아니라 사람 축**이다: 재수집이 덮지 않는다(병합 규칙
--    `pipeline.collect.music.merge_song`이 설명을 보존한다). 수기 우선 병합과 같은 계보이되, 여기서는
--    행 전체가 아니라 이 두 컬럼만의 규율이다 — `collected` 행에 설명만 붙는 것이 정상 상태다.
--
-- 연번은 이 라운드에서 1건만 배정돼 collect 컬럼 확장과 publish 계약 표면을 한 파일에 담는다
-- (0091까지의 관례는 파일 = 소유 슬라이스 하나다 — 표면이 컬럼과 같은 라운드에 서야 해서 붙였다).

-- ══════════════════════════════════════════════════════════════════════
-- ① anime_song 확장(collect 소유 — 0047 불변 장부 위의 추가형 ALTER)
-- ══════════════════════════════════════════════════════════════════════
ALTER TABLE anime_song
    ADD COLUMN IF NOT EXISTS description            TEXT NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS description_lang       TEXT NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS description_actor_id   BIGINT,
    ADD COLUMN IF NOT EXISTS description_updated_at TIMESTAMPTZ;

-- 어휘는 TEXT + CHECK + 코드 검증 병행(레포 규약). 빈 태그는 "설명 없음"이다.
ALTER TABLE anime_song DROP CONSTRAINT IF EXISTS anime_song_description_lang_ck;
ALTER TABLE anime_song ADD CONSTRAINT anime_song_description_lang_ck
    CHECK (description_lang IN ('', 'ko', 'en'));

-- 설명과 태그는 함께 있거나 함께 없다. 태그 없는 설명은 어느 뷰에 실릴지 정할 수 없고(언어를 모르는
-- 산문), 설명 없는 태그는 지운 흔적이 남아 다음 검수자가 값이 있다고 읽는다. 절단 집합은 파이썬
-- `str.strip`과 같은 축이다(0047과 같은 이유 — 1인자 `btrim`은 스페이스만 깎는다).
ALTER TABLE anime_song DROP CONSTRAINT IF EXISTS anime_song_description_tag_ck;
ALTER TABLE anime_song ADD CONSTRAINT anime_song_description_tag_ck
    CHECK ((btrim(description, E' \t\n\r\f\v\u00A0\u3000') = '') = (description_lang = ''));

-- ══════════════════════════════════════════════════════════════════════
-- ② contract.describe_song — 곡 설명 전용 갱신(publish 소유 계약 표면)
-- ══════════════════════════════════════════════════════════════════════
-- 등재 계약(⑥ `register_song`)에 설명 인자를 얹지 않고 표면을 따로 세운 이유:
--   ⓐ `register_song`은 upsert라 호출마다 `provenance='manual'`을 찍는다(재등록도 사람 권위 —
--      0082). 수집된 곡에 설명만 붙이려고 그 함수를 부르면 그 곡이 수기 행으로 바뀌어 이후 재수집이
--      곡명·가수·범위를 갱신하지 못한다. 설명 한 줄이 카탈로그 갱신을 끊는다.
--   ⓑ 같은 이유로 호출자가 곡명·종류·가수·범위를 전부 다시 실어야 한다(upsert의 필수 인자다).
--      검수 화면의 동선은 "이 곡에 설명을 단다"인데 계약은 "이 곡을 다시 등재한다"가 된다.
-- 그래서 이 함수는 **설명 3열 + 감사만** 쓰고 카탈로그 축은 건드리지 않는다. 곡을 새로 만들지도
-- 않는다 — 없는 곡의 설명은 어느 곡의 설명도 아니다(등재는 계약 ⑥의 몫).
CREATE OR REPLACE FUNCTION contract.describe_song(
    anime_id BIGINT,
    title TEXT,
    description TEXT,
    description_lang TEXT,
    actor_id BIGINT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    -- 파이썬 `str.strip`과 같은 절단 집합(스페이스·탭·개행·NBSP·전각공백).
    ws          TEXT := E' \t\n\r\f\v\u00A0\u3000';
    now_ts      TIMESTAMPTZ := now();
    clean_title TEXT;
    clean_desc  TEXT;
    clean_lang  TEXT;
BEGIN
    IF actor_id IS NULL THEN
        RAISE EXCEPTION 'actor_id는 필수다(§3 — 판정자 감사)';
    END IF;
    clean_title := btrim(COALESCE(title, ''), ws);
    IF clean_title = '' THEN
        RAISE EXCEPTION '곡명이 비었다(계약 ⑥ 검증)';
    END IF;
    clean_desc := btrim(COALESCE(description, ''), ws);
    clean_lang := btrim(COALESCE(describe_song.description_lang, ''), ws);
    IF clean_desc = '' THEN
        clean_lang := '';                     -- 삭제 = 설명·태그를 함께 비운다
    ELSIF clean_lang NOT IN ('ko', 'en') THEN
        RAISE EXCEPTION '설명 입력 언어 어휘 밖: %(ko|en)', clean_lang;
    END IF;

    UPDATE anime_song s
       SET description            = clean_desc,
           description_lang       = clean_lang,
           description_actor_id   = describe_song.actor_id,
           description_updated_at = now_ts
     WHERE s.anime_id = describe_song.anime_id
       AND s.title = clean_title;
    IF NOT FOUND THEN
        -- 곡 정체는 카탈로그 축이다 — 설명만으로 행을 만들면 수집이 모르는 곡이 뷰에 실린다.
        RAISE EXCEPTION '설명을 달 곡이 없다(먼저 등재): anime=%, title=%',
            describe_song.anime_id, clean_title;
    END IF;
    RETURN true;
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- ③ contract.v_song_review_queue — 설명 3열 합류(0091 전문 교체)
-- ══════════════════════════════════════════════════════════════════════
-- 편집 수단이 계약 함수라, 뷰가 현재 값을 주지 못하면 어드민은 자기가 방금 무엇을 덮어썼는지 알 수
-- 없다(설명은 등재 인자와 달리 원 표기가 화면 밖에 없다). 컬럼은 **끝에 붙인다** — `CREATE OR
-- REPLACE VIEW`가 기존 컬럼의 이름·타입·순서를 그대로 요구한다.
-- 미해석 줄(자산이 되지 못한 카탈로그 줄)에는 설명 자리가 없다: 붙일 곡 행이 없어서다.
CREATE OR REPLACE VIEW contract.v_song_review_queue AS
SELECT
    s.anime_id,
    s.title,
    s.kind,
    s.artist,
    s.start_ordinal,                       -- 첫 등장 통산(= 06 delta 회차 좌표)
    s.end_ordinal,                         -- 마지막 등장(NULL = 개방 범위·방영 중)
    s.episode_range,                       -- 원 표기 — 파싱 결과와의 대조 축
    s.provenance,                          -- collected|manual(수기 우선 병합의 축)
    NULL::TEXT AS issue,                   -- 자산 행 = 미해석 사유 없음
    s.description,                         -- 사람이 채운 곡 해설(원문 1본)
    s.description_lang,                    -- 그 원문의 입력 언어('' = 설명 없음)
    s.description_updated_at               -- 설명 갱신 시각(카탈로그 감사 축과 별개)
FROM anime_song s
UNION ALL
SELECT
    i.anime_id,
    i.title,
    i.kind,                                -- 소스 원 표기(어휘 밖일 수 있다)
    i.artist,
    NULL::INTEGER AS start_ordinal,        -- 좌표 없음 — 이 줄이 자산이 되지 못한 이유가 그것이다
    NULL::INTEGER AS end_ordinal,
    i.episode_range,
    'collected'::TEXT AS provenance,
    i.reason AS issue,
    ''::TEXT AS description,               -- 붙일 곡 행이 없다(설명은 자산 행의 값이다)
    ''::TEXT AS description_lang,
    NULL::TIMESTAMPTZ AS description_updated_at
FROM anime_song_issue i;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 계약 스키마만 부여(raw 테이블 미부여). 뷰 GRANT는 REPLACE가 보존한다.
-- ══════════════════════════════════════════════════════════════════════
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT EXECUTE ON FUNCTION
            contract.describe_song(BIGINT, TEXT, TEXT, TEXT, BIGINT) TO yris_admin_api;
    END IF;
END $$;
