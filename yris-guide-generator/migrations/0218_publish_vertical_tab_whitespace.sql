-- 0218 · publish 소유 · 공백 집합의 수직 탭을 PostgreSQL 버전과 상관없이 바로잡는다
--
-- PostgreSQL 16까지는 E-문자열의 `\v`를 수직 탭이 아니라 글자 v로 읽는다(17부터 수직 탭). 운영 RDS는 16이라
-- 공백 집합 `E' \t\n\r\f\v 　'`으로 값을 다듬는 쓰기 함수가 값 앞뒤의 소문자 v를 공백으로 잘라 저장했다
-- — 수기 곡의 제목 · 아티스트 · 회차 범위(`register_song`), 위키 진입 호스트(`register_onboarding_config`), 자막
-- 파일 주소 · 원천 키(`map_subtitle_file`). 테스트 DB는 17이라 드러나지 않았다.
--
-- ① 함수: 지금 설치된 정의(`pg_get_functiondef`)에서 `\f\v`를 `\f\x0b`로 바꿔 다시 만든다. 어느 마이그레이션이
--    마지막으로 정의했든 그 본문 그대로라, 다른 작업의 함수 재정의와 어떤 순서로 적용돼도 그 정의를 되돌리지
--    않는다. `CREATE OR REPLACE`라 소유자 · 권한 · 주석은 그대로다.
-- ② 제약: `anime_song_title_ck`는 만들 때 식이 고정돼(16에서는 v가 든 집합) 다시 만든다.
--
-- 이후 마이그레이션은 수직 탭을 `\x0b`로 적는다(`tests/contract/test_vertical_tab_whitespace.py`가 지킨다).

DO $$
DECLARE
    fn regprocedure;
BEGIN
    FOR fn IN
        SELECT p.oid::regprocedure
          FROM pg_proc p
          JOIN pg_namespace n ON n.oid = p.pronamespace
         WHERE n.nspname IN ('public', 'contract')
           AND strpos(p.prosrc, '\f\v') > 0
    LOOP
        EXECUTE replace(pg_get_functiondef(fn), '\f\v', '\f\x0b');
    END LOOP;
END
$$;

ALTER TABLE anime_song DROP CONSTRAINT IF EXISTS anime_song_title_ck;
ALTER TABLE anime_song
    ADD CONSTRAINT anime_song_title_ck CHECK (btrim(title, E' \t\n\r\f\x0b 　') <> '');
