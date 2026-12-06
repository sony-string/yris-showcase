-- 0107 · process 소유(자동 번역본 컬럼) + publish 소유(계약 표면) · 곡 해설 ko↔en 자동 번역
--
-- 존재 이유: 0092가 곡 해설을 **원문 1본 + 입력 언어 태그**로 앉힌 뒤, 반대 언어 표면을 채울
-- 경로가 없었다. 어드민은 한국인이라 사실상 ko로만 쓰는데 en 뷰에는 실을 문장이 없고, 지어낼
-- 수도 없어 빈칸으로 남는다(0092 ③ 주석의 「번역 경로를 탄다」가 실제로는 어디에도 없었다).
-- 이 파일이 그 번역본이 앉을 자리를 연다 — 채우는 주체는 ④ 가공의 번역 유닛이다.
--
-- ⚠️ **원문 열의 의미는 불변**이다: `description`·`description_lang`은 여전히 사람이 쓴 1본과 그
--    입력 언어다. 번역본은 별도 열에 앉고 어느 쪽이 원문인지는 태그가 계속 가른다 — 번역본을
--    원문 열에 덮으면 「사람이 쓴 문장」과 「기계가 옮긴 문장」이 표에서 구별 불가능해지고, 어드민이
--    자기 언어로 직접 쓴 원문을 자동 번역이 덮는 사고가 표현 가능해진다.
-- ⚠️ **원문이 바뀌면 번역본은 무효**다(아래 ② — NULL 리셋). 낡은 번역이 남으면 교정된 원문과
--    옛 번역이 두 언어 표면에서 서로 다른 말을 하고, 그 상태를 감지할 축이 어디에도 없다.
--    같은 문자열 재입력도 리셋한다: 값 비교로 아끼면 「공백만 고친 교정」과 「내용 교정」을 가르는
--    규칙이 SQL과 파이썬 두 벌이 되고, 아끼는 것은 호출 한 번뿐이다.
-- ⚠️ **번역 모델은 감사 열이지 무효화 축이 아니다**: 모델 교체는 릴리즈 이벤트의 전면 재실행
--    경로로 처리한다(요약 입력 해시가 모델 정체성을 담지 않는 것과 같은 규율). 열에 담는 이유는
--    "이 문장을 무엇이 옮겼나"가 검수·재현의 갈림길이라서다.

-- ══════════════════════════════════════════════════════════════════════
-- ① anime_song 확장(자동 번역본 3열 — 0047·0092 불변 장부 위의 추가형 ALTER)
-- ══════════════════════════════════════════════════════════════════════
-- 소유가 갈리는 지점이다: 표는 collect 소유지만 이 3열의 **쓰기 주체는 process**다(로스터 유도
-- 기록을 `anime_meta`에 남기는 접점과 같은 형태 — 파일 접두가 쓰기 주체를 가리킨다).
ALTER TABLE anime_song
    ADD COLUMN IF NOT EXISTS description_translated       TEXT,
    ADD COLUMN IF NOT EXISTS description_translated_at    TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS description_translated_model TEXT;

-- 번역본과 시각은 함께 있거나 함께 없다. 시각 없는 번역본은 언제 옮긴 것인지 알 수 없고(원문
-- 갱신 이후인지 이전인지가 판독 불가), 번역본 없는 시각은 지운 흔적이 남아 다음 잡이 이미 번역된
-- 것으로 읽는다.
ALTER TABLE anime_song DROP CONSTRAINT IF EXISTS anime_song_description_translated_pair_ck;
ALTER TABLE anime_song ADD CONSTRAINT anime_song_description_translated_pair_ck
    CHECK ((description_translated IS NULL) = (description_translated_at IS NULL));

-- 모델 스탬프는 번역본에 딸린 감사값이다 — 번역본 없이 남으면 지워진 번역의 모델이 다음 번역의
-- 근거로 읽힌다.
ALTER TABLE anime_song DROP CONSTRAINT IF EXISTS anime_song_description_translated_model_ck;
ALTER TABLE anime_song ADD CONSTRAINT anime_song_description_translated_model_ck
    CHECK (description_translated IS NOT NULL OR description_translated_model IS NULL);

-- 빈 번역본을 두지 않는다: 번역 실패는 **미번역**(NULL)이지 「빈 번역」이 아니다. 빈 문자열이
-- 앉으면 대상 산정(원문 존재 ∧ 번역본 NULL)이 그 곡을 완료로 보고 영영 건너뛴다 — 실패가 성공으로
-- 굳는 자리다. 절단 집합은 파이썬 `str.strip`과 같은 축이다(0047·0092와 같은 이유).
ALTER TABLE anime_song DROP CONSTRAINT IF EXISTS anime_song_description_translated_blank_ck;
ALTER TABLE anime_song ADD CONSTRAINT anime_song_description_translated_blank_ck
    CHECK (
        description_translated IS NULL
        OR btrim(description_translated, E' \t\n\r\f\v\u00A0\u3000') <> ''
    );

-- 원문 없는 번역본은 어느 문장의 번역도 아니다(설명 삭제가 번역본을 남기면 그 곡의 두 언어 표면이
-- 「원문 없음 + 번역 있음」이라는 표현 불가능한 상태가 된다).
ALTER TABLE anime_song DROP CONSTRAINT IF EXISTS anime_song_description_translated_orphan_ck;
ALTER TABLE anime_song ADD CONSTRAINT anime_song_description_translated_orphan_ck
    CHECK (
        description_translated IS NULL
        OR btrim(description, E' \t\n\r\f\v\u00A0\u3000') <> ''
    );

-- ══════════════════════════════════════════════════════════════════════
-- ② contract.describe_song — 원문 갱신·삭제 시 번역본 무효화(0096 전문 교체)
-- ══════════════════════════════════════════════════════════════════════
-- 시그니처·검증 규칙은 0096 그대로다. 달라지는 것은 UPDATE 한 곳: 원문을 쓰는 자리에서 번역본
-- 3열을 함께 비운다. 지우지 않으면 교정된 원문 옆에 옛 번역이 남고, 번역 유닛의 대상 산정
-- (원문 존재 ∧ 번역본 NULL)은 그 곡을 이미 끝난 것으로 보아 다시 옮기지 않는다 — 교정이 반대
-- 언어에는 영영 닿지 못한다.
CREATE OR REPLACE FUNCTION contract.describe_song(
    anime_id BIGINT,
    title TEXT,
    description TEXT,
    description_lang TEXT,
    actor_name TEXT DEFAULT NULL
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
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(해설 교정자 감사)';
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
       SET description             = clean_desc,
           description_lang        = clean_lang,
           description_actor_name  = btrim(describe_song.actor_name),
           description_updated_at  = now_ts,
           -- 원문이 움직였으므로 번역본은 낡았다(같은 문자열 재입력도 같은 취급 — 위 ⚠️).
           -- 다음 잡의 번역 유닛이 이 곡을 다시 대상으로 잡는다.
           description_translated       = NULL,
           description_translated_at    = NULL,
           description_translated_model = NULL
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
-- ③ contract.v_song_review_queue — 언어별 해설 2열 합류(0100 전문 교체)
-- ══════════════════════════════════════════════════════════════════════
-- 어드민은 ko로 쓰고 검수하지만, 「en 뷰에 실제로 무엇이 나가는가」는 그 화면에서만 답할 수 있다.
-- 원문 열만 실려 있으면 자동 번역이 돌았는지·무엇으로 옮겨졌는지가 화면 밖에 남아, 오역 교정의
-- 유일한 수단(원문 재입력)을 걸어야 할 시점을 알 수 없다.
--
-- 두 열은 **산출값**이다: 원문 태그가 가리키는 쪽에 원문을, 반대쪽에 번역본을 앉힌다. 어느 쪽이
-- 원문인지는 기존 `description_lang`이 계속 가른다(그래서 원문 2열을 그대로 둔다 — 산출 2열만
-- 보면 사람이 쓴 문장과 기계가 옮긴 문장이 같은 모양으로 도착한다).
-- 미번역은 반대쪽이 빈 문자열이다 — `description_translated_at`이 NULL인 것과 같은 사실이라
-- 그 시각도 함께 싣는다(「아직 안 옮겼다」와 「옮겼는데 비었다」는 애초에 ①의 CHECK가 가른다).
-- 컬럼은 **끝에 붙인다**(`CREATE OR REPLACE VIEW`가 기존 컬럼의 이름·타입·순서를 그대로 요구).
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
    s.description_updated_at,              -- 설명 갱신 시각(카탈로그 감사 축과 별개)
    s.actor_name,                          -- 수기 등재·교정자(수집분은 NULL)
    s.description_actor_name,              -- 해설을 쓴 사람(카탈로그 축과 별개)
    CASE s.description_lang                -- ko 표면 = ko 원문 또는 en 원문의 번역본
        WHEN 'ko' THEN s.description
        WHEN 'en' THEN COALESCE(s.description_translated, '')
        ELSE ''
    END AS description_ko,
    CASE s.description_lang                -- en 표면 = en 원문 또는 ko 원문의 번역본
        WHEN 'en' THEN s.description
        WHEN 'ko' THEN COALESCE(s.description_translated, '')
        ELSE ''
    END AS description_en,
    s.description_translated_at            -- NULL = 아직 안 옮겼다(반대 언어 표면이 빈 이유)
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
    NULL::TIMESTAMPTZ AS description_updated_at,
    NULL::TEXT AS actor_name,              -- 자산이 아니라 미해석 줄이다(등재자가 없다)
    NULL::TEXT AS description_actor_name,
    ''::TEXT AS description_ko,
    ''::TEXT AS description_en,
    NULL::TIMESTAMPTZ AS description_translated_at
FROM anime_song_issue i;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 전문 교체된 함수·뷰의 GRANT는 REPLACE가 보존한다(신규 객체 없음).
-- ══════════════════════════════════════════════════════════════════════
