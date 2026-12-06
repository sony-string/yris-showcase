-- 0042 — `episode_axis` 확장(0003): 회차 원제. 소유: (collect).
--
-- 회차 축엔 제목 컬럼이 하나(`title` = 위키 페이지 제목)뿐이었다. 원피스 회차 문서 제목은
-- "Episode 1"이라 TMDB 회차 원제와 **영구 불일치**이고, 그 결과 TMDB 매핑의 2순위 키(제목 정규화
-- 일치)가 구조적으로 죽어 있었다(1순위 방영일도 전량 NULL이라 매핑 실패율 100%).
--
-- 원제는 렌더 인포박스 JSON에 있다(어댑터가 축에 싣는다). **페이지 제목과 별도 컬럼**인
-- 이유: 두 값은 위키마다 같기도 다르기도 하고(주술회전·프리렌은 같고 원피스·귀멸은 다르다), 한
-- 컬럼에 합치면 발견 진단(제목 명명 패턴)과 매핑 키가 서로를 덮는다.
--
-- 축 권위는 그대로 Fandom 단일이다(계약 ⓔ) — 이 컬럼도 Fandom 산출이고 TMDB 제목은 여기 오지
-- 않는다(TMDB 산출은 `episode_source_mapping` 경유 결합 + `anime_meta_episode` 영속).

ALTER TABLE episode_axis
    ADD COLUMN IF NOT EXISTS episode_title TEXT;  -- 회차 원제(NULL = 소스에 원제 축 부재)
