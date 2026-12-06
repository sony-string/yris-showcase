package com.yris.admin.reveal;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.review.FactFixtures;
import com.yris.admin.review.ReviewFixtures;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 케이스 32 — 진격의 거인 규모 합성 작품에서 목록 쪽·상세·미리보기가 각 1초 안에 끝나는가(로컬 전용).
 *
 * <p>고정물은 파이프라인 규모 시험과 같은 모양이다 — 93화 × 블록 10 × 언어 2 = 활성 판 1,860장(판마다 이름 36개가 든 본문 약 4KB, 가림 토큰·가림
 * 기록), 정책 줄 1,004개(레지스트리 300·명단 500·자막 200 + 표기 넷 묶음 하나, 명단 300줄은 레지스트리 줄과 한 묶음), 레지스트리 줄마다 등재·엔티티,
 * 활성 delta 사실 2,790개(첫 등장 재료), 다시 만들 뷰 기록 500·변경 기록 2,000. 같은 표를 쓰는 이웃 작품(30화)도 싣는다 — 작품 조건이 실제로
 * 걸러야 하는 행이다.
 *
 * <p>시간은 HTTP 경계에서 잰다(데워 한 번 부른 뒤 세 번). 고정물 적재가 무겁고 시간이 기계마다 달라 PR CI에서는 돌리지 않는다 — {@code
 * YRIS_SCALE_IT=1}로 켠다. 잰 값은 표준 출력에 남긴다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "YRIS_SCALE_IT", matches = "1")
class NameRevealScaleIT {

  private static final long WORK = 950001L;
  private static final long NEIGHBOR = 950002L;
  private static final long LIMIT_MILLIS = 1_000;
  private static final int REPEAT = 3;
  private static final String GROUP = "zeke";

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    NameRevealFixtures.clear(guideGen());
    ReviewFixtures.clear(guideGen());
    FactFixtures.clear(guideGen());
  }

  @Test
  @DisplayName("활성 판 1,860·정책 줄 1,004에서 목록 쪽·검색·상세·미리보기(최악)가 각 1초 안이다")
  void staysUnderOneSecond() {
    seed(WORK, 93);
    seed(NEIGHBOR, 30);
    guideGen().sql("ANALYZE").update();

    String base = "/v1/anime/%d/name-reveals".formatted(WORK);
    String group = base + "/" + NameRevealFixtures.ref(GROUP);
    String previewBody =
        """
        {"rows": [
          {"nameKey": "Zeke", "seenRevealStart": 1, "seenBasis": "subtitle",
           "change": true, "revealStart": null},
          {"nameKey": "Zeke Yeager", "seenRevealStart": 1, "seenBasis": "subtitle",
           "change": true, "revealStart": null},
          {"nameKey": "지크", "seenRevealStart": 1, "seenBasis": "subtitle",
           "change": true, "revealStart": null},
          {"nameKey": "950001:character:zeke", "seenRevealStart": 1, "seenBasis": "registry",
           "change": true, "revealStart": null}]}
        """;
    Map<String, Supplier<MvcTestResult>> calls = new LinkedHashMap<>();
    calls.put("목록 1쪽", () -> get(base));
    calls.put("목록 3쪽", () -> get(base + "?page=3"));
    calls.put("목록 검색", () -> get(base + "?q={q}", "person01"));
    calls.put("상세(표기 넷 묶음)", () -> get(group));
    calls.put("미리보기(1화 → 끝까지 가림, 두 언어 전 구간)", () -> post(group + "/preview", previewBody));

    Map<String, List<Long>> timings = new LinkedHashMap<>();
    for (Map.Entry<String, Supplier<MvcTestResult>> call : calls.entrySet()) {
      assertThat(call.getValue().get()).as(call.getKey()).hasStatusOk();
      List<Long> millis = new ArrayList<>();
      for (int round = 0; round < REPEAT; round++) {
        long started = System.nanoTime();
        MvcTestResult result = call.getValue().get();
        millis.add((System.nanoTime() - started) / 1_000_000);
        assertThat(result).as(call.getKey()).hasStatusOk();
      }
      timings.put(call.getKey(), millis);
    }

    timings.forEach(
        (name, millis) -> System.out.printf("[name-reveal-scale] %s: %s ms%n", name, millis));
    timings.forEach(
        (name, millis) -> assertThat(millis).as(name).allMatch(value -> value < LIMIT_MILLIS));
  }

  /** 한 작품의 정책 줄·등재·엔티티·delta·활성 판·기록표·변경 기록 — 의사 난수 대신 번호 산술로 결정적이다. */
  private void seed(long anime, int episodes) {
    JdbcClient db = guideGen();
    db.sql(
            """
            INSERT INTO name_exposure_policy
                   (anime_id, name_key, surface, surfaces, reveal_start, source, reveal_basis,
                    group_key, name_role)
            SELECT :anime, k.key, k.surface, ARRAY[k.surface],
                   CASE WHEN k.i % 10 = 0 THEN NULL ELSE (k.i * 37) % (:episodes + 10) + 1 END,
                   k.source, CASE WHEN k.source = 'registry' THEN 'registry' ELSE 'subtitle' END,
                   k.group_key, k.source
              FROM (
                SELECT i, :anime || ':character:c' || lpad(i::text, 3, '0') AS key,
                       'Person' || lpad(i::text, 3, '0') || ' Surname' AS surface, 'registry' AS source,
                       :anime || ':character:c' || lpad(i::text, 3, '0') AS group_key
                  FROM generate_series(0, 299) i
                UNION ALL
                SELECT i, '명단' || lpad(i::text, 3, '0'), '명단인물' || lpad(i::text, 3, '0'), 'roster',
                       CASE WHEN i < 300 THEN :anime || ':character:c' || lpad(i::text, 3, '0')
                            ELSE '명단' || lpad(i::text, 3, '0') END
                  FROM generate_series(0, 499) i
                UNION ALL
                SELECT i, 'Sub' || lpad(i::text, 3, '0'), 'Sub' || lpad(i::text, 3, '0'), 'subtitle',
                       'Sub' || lpad(i::text, 3, '0')
                  FROM generate_series(0, 199) i
              ) k
            """)
        .param("anime", anime)
        .param("episodes", episodes)
        .update();
    if (anime == WORK) {
      db.sql(
              """
              INSERT INTO name_exposure_policy
                     (anime_id, name_key, surface, surfaces, reveal_start, source, reveal_basis,
                      group_key, name_role)
              VALUES (:anime, 'Zeke', 'Zeke', '{Zeke}', 1, 'subtitle', 'subtitle', 'zeke', 'subtitle'),
                     (:anime, 'Zeke Yeager', 'Zeke Yeager', '{"Zeke Yeager"}', 1, 'roster', 'subtitle',
                      'zeke', 'roster'),
                     (:anime, '지크', '지크', '{지크}', 1, 'roster', 'subtitle', 'zeke', 'roster'),
                     (:anime, :zeke, 'Zeke Jaeger', '{"Zeke Jaeger"}', 1, 'registry', 'registry', 'zeke',
                      'registry')
              """)
          .param("anime", anime)
          .param("zeke", anime + ":character:zeke")
          .update();
    }
    db.sql(
            """
            INSERT INTO entity (entity_id, anime_id, kind, origin_lane)
            SELECT name_key, anime_id, 'character', 'canon'
              FROM name_exposure_policy WHERE anime_id = :anime AND source = 'registry'
            """)
        .param("anime", anime)
        .update();
    db.sql(
            """
            INSERT INTO glossary_entry
                   (anime_id, entity_id, surface_en, display_ko, is_person, provenance, match_stage)
            SELECT anime_id, name_key, surface,
                   CASE WHEN name_key LIKE '%:zeke' THEN '지크 예거' ELSE '한국어' || right(name_key, 3) END,
                   true, 'exact-match', 'exact-key'
              FROM name_exposure_policy WHERE anime_id = :anime AND source = 'registry'
            """)
        .param("anime", anime)
        .update();
    db.sql(
            """
            WITH blocks AS (
              SELECT b, ord FROM unnest(ARRAY['episode-summary', 'character-graph', 'season-summary',
                                              'clue-board', 'timeline', 'music-releases', 'world-memo',
                                              'battle-record', 'deduction-board', 'ability-table'])
                     WITH ORDINALITY AS t(b, ord))
            INSERT INTO delta_version
                   (anime_id, episode_ordinal, block, lane, version, max_episode_touched, provenance,
                    body_hash)
            SELECT :anime, e, blocks.b, 'canon', 1, e, 'extracted', 'bh'
              FROM generate_series(1, :episodes) e CROSS JOIN blocks
            """)
        .param("anime", anime)
        .param("episodes", episodes)
        .update();
    db.sql(
            """
            INSERT INTO delta_fact (delta_version_id, fold_key, kind, payload, citations)
            SELECT v.delta_version_id,
                   :anime || ':character:c'
                     || lpad(((v.episode_ordinal * 31 + length(v.block) * 7 + j * 101) % 300)::text, 3, '0'),
                   'new', '{}'::jsonb, '[]'::jsonb
              FROM delta_version v CROSS JOIN generate_series(1, 3) j
             WHERE v.anime_id = :anime
            """)
        .param("anime", anime)
        .update();
    db.sql(
            """
            INSERT INTO delta_active_pointer (anime_id, episode_ordinal, block, active_version)
            SELECT anime_id, episode_ordinal, block, 1 FROM delta_version WHERE anime_id = :anime
            """)
        .param("anime", anime)
        .update();
    db.sql(
            """
            WITH surf AS (
              SELECT array_agg(surface ORDER BY name_key COLLATE "C")
                       || ARRAY['Zeke', 'Zeke Yeager', '지크', '지크 예거'] AS s
                FROM name_exposure_policy WHERE anime_id = :anime),
            blocks AS (
              SELECT b, ord FROM unnest(ARRAY['episode-summary', 'character-graph', 'season-summary',
                                              'clue-board', 'timeline', 'music-releases', 'world-memo',
                                              'battle-record', 'deduction-board', 'ability-table'])
                     WITH ORDINALITY AS t(b, ord)),
            cells AS (
              SELECT n, blocks.b, blocks.ord, l.lang, l.li
                FROM generate_series(1, :episodes) n CROSS JOIN blocks
                CROSS JOIN (VALUES ('en', 0), ('ko', 1)) AS l(lang, li))
            INSERT INTO materialized_view
                   (anime_id, boundary_n, lang, block_type, status, input_hash, payload,
                    mask_token_count, masked_surfaces)
            SELECT :anime, c.n, c.lang, c.b, 'published', 'h',
                   jsonb_build_object('view', jsonb_build_object(
                       'items', jsonb_build_array(jsonb_build_object('text', t.text, 'n', c.n)),
                       'episodeAbsolute', c.n)),
                   cardinality(m.masked), m.masked
              FROM cells c CROSS JOIN surf
             CROSS JOIN LATERAL (
               SELECT string_agg(format(
                        'During the expedition beyond the wall the scouts regroup at the forest edge; %s'
                        || ' argues with %s that the titan''s movement means the enemy already knows the'
                        || ' route, and the squad changes formation. ',
                        surf.s[1 + ((c.n * 131 + c.ord * 17 + c.li * 7 + k * 2) % cardinality(surf.s))],
                        surf.s[1 + ((c.n * 131 + c.ord * 17 + c.li * 7 + k * 2 + 1)
                                    % cardinality(surf.s))]), '') AS text
                 FROM generate_series(0, 17) k) t
             CROSS JOIN LATERAL (
               SELECT COALESCE(array_agg(surf.s[1 + ((c.n * 131 + c.ord * 17 + c.li * 7 + j * 2)
                                                     % cardinality(surf.s))]), '{}') AS masked
                 FROM generate_series(1, (c.n + c.ord + c.li) % 5) j) m
            """)
        .param("anime", anime)
        .param("episodes", episodes)
        .update();
    if (anime != WORK) {
      return;
    }
    db.sql(
            """
            INSERT INTO name_reveal_rebuild_pending
                   (anime_id, boundary_n, lang, block_type, name_key, direction,
                    baseline_reveal_start, surface_hit, change_id)
            SELECT DISTINCT ON (boundary_n, lang, block_type, name_key)
                   :anime, boundary_n, lang, block_type, name_key, 'mask', 1, hit, 1
              FROM (
                SELECT 1 + (i * 7) % 93 AS boundary_n, CASE WHEN i % 2 = 0 THEN 'en' ELSE 'ko' END AS lang,
                       (ARRAY['episode-summary', 'character-graph', 'timeline'])[1 + i % 3] AS block_type,
                       (SELECT name_key FROM name_exposure_policy
                         WHERE anime_id = :anime ORDER BY name_key OFFSET (i * 13) % 1000 LIMIT 1) AS name_key,
                       i % 2 = 0 AS hit
                  FROM generate_series(1, 500) i) r
            """)
        .param("anime", anime)
        .update();
    db.sql(
            """
            INSERT INTO name_reveal_change
                   (anime_id, name_key, group_key, change_kind, before_reveal_start, after_reveal_start,
                    actor_name, reason, created_at)
            SELECT :anime, p.name_key, COALESCE(p.group_key, p.name_key), 'save', 1, 2, 'kim', '규모',
                   TIMESTAMPTZ '2026-01-01 00:00:00+00' + make_interval(secs => i)
              FROM generate_series(1, 2000) i
              JOIN LATERAL (SELECT name_key, group_key FROM name_exposure_policy
                             WHERE anime_id = :anime ORDER BY name_key OFFSET (i * 17) % 1000 LIMIT 1) p
                ON true
            """)
        .param("anime", anime)
        .update();
    db.sql(
            """
            INSERT INTO view_rebuild_pending (anime_id, boundary_n, lang, block_type, recorded_job_id)
            SELECT :anime, n, 'en', b, gen_random_uuid()
              FROM generate_series(1, 93, 7) n
             CROSS JOIN unnest(ARRAY['episode-summary', 'character-graph', 'season-summary']) b
            """)
        .param("anime", anime)
        .update();
  }

  private MvcTestResult get(String uriTemplate, Object... uriVariables) {
    return mvc.get()
        .uri(uriTemplate, uriVariables)
        .session(
            AdminSessionTestSupport.authenticatedSession(
                AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
        .exchange();
  }

  private MvcTestResult post(String uri, String body) {
    return mvc.post()
        .uri(uri)
        .session(
            AdminSessionTestSupport.authenticatedSession(
                AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
