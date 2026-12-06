-- 0076 · publish 소유 · contract.v_subtitle_absence_queue 개정 — 소스 진입 링크 합류
--
-- 0072가 이 뷰를 낼 때 진입 링크는 범위 밖이었다: 「부재는 파일이 아니라 회차의 성질이라 걸 링크가
-- 특정되지 않는다」 — 작품↔엔트리 대응이 어디에도 남지 않아서였다. 0075가 그 대응을 영속하고
-- 회차별로 열어야 할 엔트리를 백킹 행에 적으므로, 이제 큐가 진입점을 함께 낼 수 있다.
--
-- 백킹은 subtitle 소유다(0070+0075) — 이 파일은 그 위 읽기 뷰만 갈아 끼운다(0072와 같은 규율).
-- 0072는 불변 장부라 고치지 않고 `CREATE OR REPLACE`로 얹는다. 컬럼은 **끝에 붙인다** — 기존 컬럼의
-- 이름·타입·순서를 건드리면 교체 자체가 거부되고, 소비자 DTO도 자리로 읽는다.

-- ══════════════════════════════════════════════════════════════════════
-- v_subtitle_absence_queue — 미확정 부재 후보 + 소스 진입 링크
-- ══════════════════════════════════════════════════════════════════════
--   source_entry     = 그 회차를 확인하려면 열어야 할 엔트리(빈 문자열 = 특정 불가) ·
--   source_entry_url = 그 엔트리의 링크(빈 문자열 = 대응 미영속·엔트리 미특정).
-- 링크가 비는 것은 정상 상태다 — 엉뚱한 시즌 폴더로 보내느니 비운다. 어드민은 종전대로 소스를
-- 직접 찾으면 되고, 잘못된 링크처럼 확정을 오도하지는 않는다.
-- 조인은 LEFT다: 대응이 아직 없어도 부재 후보 자체는 큐에 떠야 한다(진입 링크 부재로 확인 대기분이
-- 통째로 사라지면 잡이 영영 안 풀린다).
CREATE OR REPLACE VIEW contract.v_subtitle_absence_queue AS
SELECT
    sai.anime_id,
    sai.source,
    sai.episode_ordinal,
    sai.candidate_count,
    sai.marker,
    sai.is_confirmed,                     -- 산출값 — 이 뷰는 미확정분만
    sai.entry                AS source_entry,
    COALESCE(sse.entry_url, '') AS source_entry_url
FROM subtitle_absence_issue sai
LEFT JOIN subtitle_source_entry sse
       ON sse.anime_id = sai.anime_id
      AND sse.source = sai.source
      AND sse.entry = sai.entry
WHERE NOT sai.is_confirmed
ORDER BY sai.anime_id, sai.source, sai.episode_ordinal;

-- GRANT는 뷰 교체로 사라지지 않는다(같은 객체) — 재부여 불요.
