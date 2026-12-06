-- 0049 · extract 소유 · delta_version(0010 확장) — provenance 값 집합 개정
--
-- 삽입곡 블록 delta가 **LLM을 타지 않는 경로**로 생긴다: 작품 음악 자산(`anime_song` 0047)에서
-- 결정론적으로 append된다. 종전 4종(extracted·enriched-auto·enriched-manual·corrected)에는 그 유래를
-- 담을 값이 없어, 이 delta들이 `extracted`를 달면 **채점·평가 지표에서 LLM 산출과 섞인다**(추출
-- 커버리지·격리율의 모수가 오염된다 — 주제 키 규약이 막으려던 것과 같은 형태의 지표 왜곡).
--
--   `collected` = **LLM 비경유 결정론 수집 유래**
--
-- ⚠️ 사람/기계 구분이 **아니다**: 곡 수기 등록분도 같은 결정론 경로로 delta가 되므로 이 값을
--    단다. 사람 권위 표지(재수집 비덮어쓰기)는 자산 행의 `anime_song.provenance='manual'`이 이미
--    갖고 있고 그 축이 병합을 집행한다 — delta 층에 사람 표지를 또 두면 두 축이 갈린다.
--    (같은 규율의 선례: 0044 `manual-dict`가 `manual` provenance를 달지 않는 근거.)
-- ⚠️ 0010은 불변 장부라 CHECK 교체는 이 신규 번호에서 추가형으로 수행한다(선례 0028·0031·0044).

ALTER TABLE delta_version
    DROP CONSTRAINT IF EXISTS delta_provenance_ck;
ALTER TABLE delta_version
    ADD CONSTRAINT delta_provenance_ck CHECK (
        provenance IN ('extracted', 'enriched-auto', 'enriched-manual', 'corrected', 'collected')
    );
