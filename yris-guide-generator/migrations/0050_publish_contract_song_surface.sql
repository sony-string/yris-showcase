-- 0050 · publish 소유 · contract 스키마 확장 — 쓰기 계약 ⑥(register_song)
--
-- 곡 수기 등록·교정 표면. 백킹 raw 테이블 `anime_song`은 **collect 소유**(0047)이며
-- 이 파일은 그 위 계약 함수만 등재한다(DDL 비침범 — 0033·0045 선례).
--
-- 이 채널이 필요한 이유는 위키별 편차다: 작품 음악 카탈로그 표가 있는 위키는 소수고(실측 원피스는
-- 있고 귀멸은 없다), 극중 삽입곡(`insert`)은 어느 위키의 OP/ED 표에도 없다. 등록분은 수집분과 **같은
-- 결정론 delta 경로**를 탄다(`pipeline.store_bridge.MusicDeltaAppender`) — 채널이 산출을 가르지 않는다.
--
-- 패턴은 **즉시 upsert**다(잡 불요 — 검수 리드타임): `correct_anime_meta`(0033 ④)·`register_manual_term`
-- (0045 ⑤)과 같은 계보이며 `enqueue_review_command`(명령 큐) 계보가 아니다. 근거는 저장 시점에 소화할
-- 파급이 없다는 것 — 곡 자산은 **다음 수집 잡의 입력**이고 그 잡이 delta를 append한다.
--
-- **교정 = 같은 곡명 재호출**이다(등록·교정 2행위를 한 표면으로). 등재 철회(삭제)는 이번 범위 밖.
--
-- ⚠️ 회차 범위 검증을 SQL에서 한다 — 파이썬(`pipeline.collect.music.parse_episode_range`)과 **같은
--    형태 집합**(`N` · `N-M` · `N-`(개방) · 쉼표 다구간) + **같은 정합 검증 3종**(1-기반 · 끝 ≥ 시작 ·
--    INTEGER 상한)을 건다. 파이썬 쪽이 형태에서 상위집합이다(en dash·물결표까지 받는다): 어드민
--    입력은 하이픈만 쓰므로 좁은 쪽을 계약 표면에 둔다(위키 표기 변형은 수집 경로에서만 나온다).
--    저장하는 `start_ordinal`·`end_ordinal`도 같은 규칙으로 접는다(최소 시작 · 최대 끝 · 개방이면
--    NULL) — 여기서 갈리면 같은 곡이 어드민 등록과 재수집에서 다른 회차에 delta를 낸다.
-- ⚠️ 공백은 **파이썬 `str.strip`과 같은 집합**으로 깎는다: PG의 1인자 `btrim(text)`은 스페이스만
--    깎아서, 탭이 붙은 곡명이 계약 함수와 파이프라인에서 다른 값으로 저장된다(같은 곡이 PK 2행 —
--    0047이 파생 키를 없앤 이유였던 실패 형태가 공백 축에서 재현된다). 구간 문자열도 같은 집합으로
--    털고 나서 검사한다 — 안 그러면 `1-<탭>`이 정규식은 통과하고 캐스트에서 **원시 SQLSTATE**로
--    새어 나가 오류 신호 축이 깨진다.
-- ⚠️ 계약 관례상 actor_id는 필수인데 PG는 default 파라미터 뒤 non-default를 금지한다 →
--    actor_id DEFAULT NULL + 본문 NOT NULL 강제(선례 = 0023 계약 ②·0033 ④·0045 ⑤).
-- ⚠️ SECURITY DEFINER: admin-api는 raw `anime_song` GRANT가 없다(anti-corruption layer).
-- ⚠️ 충돌 대상은 **제약 이름**으로 지목한다 — 컬럼 목록 형태는 같은 이름의 함수 파라미터와 모호해져
--    실행 시 거부된다(0033 라이브 실측). 파라미터 이름은 계약이라 바꿀 수 없다.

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
    RETURN true;
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 신규 표면분(0023·0033·0045와 같은 규율: contract 스키마만, raw 미GRANT)
-- ══════════════════════════════════════════════════════════════════════
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT EXECUTE ON FUNCTION
            contract.register_song(BIGINT, TEXT, TEXT, TEXT, TEXT, BIGINT) TO yris_admin_api;
    END IF;
END $$;
