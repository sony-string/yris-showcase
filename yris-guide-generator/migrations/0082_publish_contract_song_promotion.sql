-- 0082 · publish 소유 · contract.register_song 개정 — 수기 곡 등재 시 곡 목록 원천 자동 승격
--
-- 존재 이유: 원천 선언이 없는 작품(`music_source = 'none'`)에 수기 곡을 등재하면 등재 자체는 조용히
-- 성공하는데 그 곡이 어디에도 나타나지 않는다. 삽입곡 블록은 원천 선언이 있어야 고를 수 있으므로
-- (등록 함수 0069의 거부 규칙) 그런 작품의 블록 선택에는 애초에 삽입곡 블록이 없고, 곡은 자산 표에만
-- 앉은 채 뷰로 나가지 않는다. 운영자에게는 「등록했는데 안 보인다」로만 보이고 왜인지는 화면 어디에도
-- 없다 — 등록을 다시 손보면 풀리지만 그 사실을 알 길이 없는 형태의 공백이다.
--
-- 그래서 **등재를 곧 사용 선언으로 읽는다**: 원천이 없던 작품이면 원천을 `manual`로 올리고 삽입곡
-- 블록을 선택 집합에 합류시킨다. 반영은 다음 잡부터다(등재가 재생성을 발동시키지는 않는다 — 발동
-- 경로는 별개 기능이다). 등재를 거부해 운영자에게 등록 재수정을 왕복시키는 대안은 기각됐다: 수기
-- 등재의 의도가 곧 그 원천을 쓰겠다는 선언이라 되물을 것이 없다.
--
-- `wiki_catalog` 작품의 수기 등재는 현행 그대로다(이미 원천이 서 있고 병합은 수기 우선) — 승격은
-- **선언이 없던 작품에만** 일어난다. 등록 자체가 없는 작품은 승격 대상이 아니다: 올릴 설정 행이 없고,
-- 그 작품은 등록 전이라 어차피 잡을 돌리지 못한다(곡 자산은 그대로 남아 등록 시점에 합류한다).
--
-- 0050은 불변 장부라 그 파일을 고치지 않고 여기서 함수 전문을 교체한다(다른 분기는 원문 그대로).

CREATE OR REPLACE FUNCTION contract.register_song(
    anime_id BIGINT,
    title TEXT,
    artist TEXT,
    kind TEXT,
    episode_range TEXT,
    actor_id BIGINT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    -- 파이썬 `str.strip`과 같은 절단 집합(스페이스·탭·개행·NBSP·전각공백).
    ws         TEXT := E' \t\n\r\f\v\u00A0\u3000';
    max_ord    INTEGER := 2147483647;    -- INTEGER 상한(`anime_song` 컬럼 타입) — 캐스트 전 가드
    now_ts     TIMESTAMPTZ := now();
    clean_title TEXT;
    clean_range TEXT;
    segments   TEXT[];
    segment    TEXT;
    parts      TEXT[];
    seg_start  INTEGER;
    seg_end    INTEGER;
    min_start  INTEGER := NULL;
    max_end    INTEGER := NULL;
    open_ended BOOLEAN := false;
BEGIN
    IF actor_id IS NULL THEN
        RAISE EXCEPTION 'actor_id는 필수다(§3 — 판정자 감사)';
    END IF;
    clean_title := btrim(COALESCE(title, ''), ws);
    IF clean_title = '' THEN
        RAISE EXCEPTION '곡명이 비었다(계약 ⑥ 검증)';
    END IF;
    IF kind IS NULL OR kind NOT IN ('OP', 'ED', 'insert') THEN
        RAISE EXCEPTION '곡 종류 어휘 밖: %(OP|ED|insert)', kind;
    END IF;
    clean_range := btrim(COALESCE(episode_range, ''), ws);
    IF clean_range = '' THEN
        RAISE EXCEPTION '회차 범위가 비었다(계약 ⑥ 검증): title=%', clean_title;
    END IF;

    segments := regexp_split_to_array(clean_range, ',');
    FOREACH segment IN ARRAY segments LOOP
        -- 구간 안 공백을 먼저 턴다(정규식 통과 후 캐스트에서 터지는 경로 차단).
        segment := regexp_replace(segment, '[[:space:]]', '', 'g');
        IF segment !~ '^\d{1,10}(-\d{0,10})?$' THEN
            RAISE EXCEPTION '회차 범위 해석 불가: %(형태 = N · N-M · N- · 쉼표 다구간)', clean_range;
        END IF;
        parts := regexp_split_to_array(segment, '-');
        IF length(parts[1]) > 10 OR parts[1]::NUMERIC > max_ord THEN
            RAISE EXCEPTION '통산 회차 상한 초과: %', clean_range;
        END IF;
        seg_start := parts[1]::INTEGER;
        IF array_length(parts, 1) = 1 THEN
            seg_end := seg_start;                       -- 단일 회차
        ELSIF parts[2] = '' THEN
            seg_end := NULL; open_ended := true;        -- `N-` 개방 범위(방영 중)
        ELSE
            IF parts[2]::NUMERIC > max_ord THEN
                RAISE EXCEPTION '통산 회차 상한 초과: %', clean_range;
            END IF;
            seg_end := parts[2]::INTEGER;
        END IF;
        IF seg_start < 1 THEN
            RAISE EXCEPTION '통산 회차는 1-기반이다: %', clean_range;
        END IF;
        IF seg_end IS NOT NULL AND seg_end < seg_start THEN
            RAISE EXCEPTION '구간의 끝이 시작보다 앞선다: %', clean_range;
        END IF;
        min_start := LEAST(COALESCE(min_start, seg_start), seg_start);
        IF seg_end IS NOT NULL THEN
            max_end := GREATEST(COALESCE(max_end, seg_end), seg_end);
        END IF;
    END LOOP;
    IF min_start IS NULL THEN
        RAISE EXCEPTION '회차 범위 해석 불가: %', clean_range;
    END IF;
    IF open_ended THEN
        max_end := NULL;                                -- 미상을 숫자로 채우지 않는다
    END IF;

    INSERT INTO anime_song (anime_id, title, kind, artist, start_ordinal, end_ordinal,
                            episode_range, provenance, actor_id, created_at, updated_at)
    VALUES (register_song.anime_id, clean_title, kind, btrim(COALESCE(artist, ''), ws),
            min_start, max_end, clean_range, 'manual',
            register_song.actor_id, now_ts, now_ts)
    ON CONFLICT ON CONSTRAINT anime_song_pkey DO UPDATE
        SET kind = EXCLUDED.kind,
            artist = EXCLUDED.artist,
            start_ordinal = EXCLUDED.start_ordinal,
            end_ordinal = EXCLUDED.end_ordinal,
            episode_range = EXCLUDED.episode_range,
            provenance = 'manual',              -- 재등록도 사람 권위(재수집이 덮지 않는 표지 유지)
            actor_id = EXCLUDED.actor_id,
            updated_at = now_ts;

    -- 곡 목록 원천 자동 승격 — 선언이 없던 작품에만. 블록 합류는 중복을 만들지 않는다(등록 함수가
    -- 선택 집합의 중복을 거부하므로 여기서 두 번 넣으면 다음 재등록이 그 행을 못 고친다).
    -- 감사 스탬프는 등록 설정의 기존 축을 쓴다: `actor_id`는 「이 설정을 마지막으로 쓴 사람」이고
    -- (재등록도 같은 의미로 덮는다) `updated_at`은 그 시각이다.
    UPDATE onboarding_config oc
       SET music_source = 'manual',
           block_selection = CASE
               WHEN 'music-releases' = ANY(oc.block_selection) THEN oc.block_selection
               -- 캐스트를 붙여야 문자열 하나를 원소로 붙인다(없으면 배열 리터럴로 읽어 거부된다).
               ELSE oc.block_selection || 'music-releases'::TEXT
           END,
           actor_id = register_song.actor_id,
           updated_at = now_ts
     WHERE oc.anime_id = register_song.anime_id
       AND oc.music_source = 'none';

    RETURN true;
END;
$$;

-- 함수 전문 교체라 GRANT는 유지된다(REPLACE는 소유자·권한을 보존). 계정 부재 환경에서도 멱등하게
-- 두려고 원본과 같은 조건부 GRANT를 재실행한다.
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT EXECUTE ON FUNCTION
            contract.register_song(BIGINT, TEXT, TEXT, TEXT, TEXT, BIGINT) TO yris_admin_api;
    END IF;
END $$;
