package com.yris.cowatch.catalog;

import static com.yris.cowatch.catalog.SqlOutcome.OK;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.PostgresDataJpaTest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * OTT 공용 링크 표(V27, 영화 코드는 V29)를 새 DB에 직접 적용해 보는 검사. 표시 이름의 {@code 케이스 n}은 {@code
 * yris-docs/story/fdh-409-같이보기-tving-지원/fdh-410-tving-계약-db/spec.md} §4 케이스 표 번호다.
 *
 * <p>옮기기(케이스 2~7)는 V26까지 적용한 DB에 행 M을 넣고 끝까지 적용한다. 제약(케이스 8~12)은 끝까지 적용한 DB에 작은 바탕 행만 넣고 본다. 영화
 * 코드(케이스 78, V29)는 V28까지 적용한 DB에 바탕 행과 회차 링크를 넣고 끝까지 적용한다. 공유 컨테이너의 {@code yris_cowatch}는 컨텍스트가 이미
 * 끝까지 적재했으므로 컨테이너 안에 새 DB를 만든다({@code CatalogMigrationTest}와 같은 방식). {@code CREATE DATABASE}는 트랜잭션
 * 안에서 돌지 않으므로 테스트 트랜잭션을 끈다.
 */
@PostgresDataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class OttLinkMigrationTest {

  private static final String DATABASE = "ott_link_migration";

  /** 행 M 작품 1의 넷플릭스 수집 실패 시각(t0). */
  private static final String T0 = "2026-11-01 10:00:00+09";

  @Value("${spring.datasource.url}")
  private String sharedUrl;

  @Value("${spring.datasource.username}")
  private String superuserName;

  @Value("${spring.datasource.password}")
  private String superuserPassword;

  @Autowired private DataSource dataSource;

  @BeforeEach
  void createDatabase() {
    superuser().sql("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)").update();
    superuser().sql("CREATE DATABASE " + DATABASE).update();
  }

  @AfterEach
  void dropDatabase() {
    superuser().sql("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)").update();
  }

  @Test
  @DisplayName(
      "케이스 2·4 — 행 M을 넣고 끝까지 적용하면 넷플릭스 작품 행 10~13이 같은 ID·NETFLIX·글자 외부 ID로 옮겨지고, 지운 행은 지운 그대로,"
          + " 남는 영상은 text[], 판·묶음·시작은 비며 지운 회차와 같은 영상 코드에도 유일 위반 없이 적용된다")
  void movesNetflixTitles() {
    MigrateResult result = migrateWithRowM();

    assertThat(result.success).as("케이스 4 — 104·105가 같은 81001004여도 적용 성공").isTrue();
    assertThat(result.migrations).extracting(migration -> migration.version).contains("27");
    assertThat(
            db().sql(
                    """
                    SELECT format('%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s', id, cowatch_title_id,
                                  provider, external_id, found_by, attach_order, title_mismatch,
                                  leftover_video_ids, pg_typeof(leftover_video_ids),
                                  deleted_at IS NOT NULL,
                                  coalesce(version, '-') || coalesce(bundle_code, '-'),
                                  coalesce(start_cowatch_episode_id::text, '-'))
                      FROM cowatch_ott_title ORDER BY id
                    """)
                .query(String.class)
                .list())
        .containsExactly(
            "10|1|NETFLIX|80000010|AUTO|1|f|{81009991}|text[]|f|--|-",
            "11|1|NETFLIX|80000011|MANUAL|2|t|{}|text[]|t|--|-",
            "12|2|NETFLIX|80000012|AUTO|1|f|{}|text[]|f|--|-",
            "13|3|NETFLIX|80000013|AUTO|1|f|{}|text[]|t|--|-");
    assertThat(
            db().sql(
                    """
                    SELECT count(*) FROM cowatch_ott_title o
                      JOIN cowatch_netflix_title n ON n.id = o.id
                     WHERE o.created_at = n.created_at
                       AND o.deleted_at IS NOT DISTINCT FROM n.deleted_at
                    """)
                .query(Long.class)
                .single())
        .as("만든 시각·지운 시각이 옛 행 그대로")
        .isEqualTo(4);
  }

  @Test
  @DisplayName(
      "케이스 3 — 살아 있는 회차의 링크·사라짐 모양만 넷플릭스 링크 행으로 옮기고, 빈 칸 회차와 지운 회차는 행이 없으며 길이·구간은 비고 고친 시각은"
          + " 회차 값이다")
  void movesLiveEpisodeLinks() {
    assertThat(migrateWithRowM().success).isTrue();

    assertThat(
            db().sql(
                    """
                    SELECT format('%s|%s|%s|%s|%s|%s|%s', cowatch_episode_id, provider,
                                  coalesce(video_id, '-'), coalesce(gone_video_id, '-'),
                                  ott_title_ref, link_source,
                                  num_nonnulls(runtime_sec, opening_start_sec, opening_end_sec,
                                               recap_start_sec, recap_end_sec))
                      FROM cowatch_episode_link ORDER BY cowatch_episode_id
                    """)
                .query(String.class)
                .list())
        .containsExactly(
            "101|NETFLIX|81001001|-|10|AUTO|0",
            "102|NETFLIX|-|81001002|10|MANUAL|0",
            "105|NETFLIX|81001004|-|12|MANUAL|0");
    assertThat(
            db().sql(
                    """
                    SELECT count(*) FROM cowatch_episode_link l
                      JOIN cowatch_episode e ON e.id = l.cowatch_episode_id
                     WHERE l.updated_at = e.updated_at
                    """)
                .query(Long.class)
                .single())
        .as("updated_at = 회차 값")
        .isEqualTo(3);
  }

  @Test
  @DisplayName("케이스 5 — 옮긴 뒤 ID 없이 OTT 작품 행을 넣으면 최대 ID 다음(14)을 받는다")
  void bumpsSequenceAfterMaxId() {
    assertThat(migrateWithRowM().success).isTrue();

    assertThat(
            db().sql(
                    """
                    INSERT INTO cowatch_ott_title
                        (cowatch_title_id, provider, external_id, found_by, attach_order, version)
                    VALUES (1, 'TVING', 'P001336142', 'MANUAL', 2, 'SUB') RETURNING id
                    """)
                .query(Long.class)
                .single())
        .isEqualTo(14L);
  }

  @Test
  @DisplayName(
      "케이스 6 — 살아 있는 작품의 넷플릭스 수집 실패만 상태 행 하나로 옮기고(실패 시각 = 그 수집 시각, 마지막 성공 null), 작품 표 실패 칸은"
          + " 그대로다")
  void movesNetflixFailure() {
    assertThat(migrateWithRowM().success).isTrue();

    assertThat(
            db().sql(
                    """
                    SELECT format('%s|%s|%s|%s|%s|%s|%s', cowatch_title_id, provider,
                                  last_error_stage, last_error_code, last_error_message,
                                  last_error_at = CAST(:t0 AS timestamptz),
                                  coalesce(last_collected_at::text, 'null'))
                      FROM cowatch_title_ott_status
                    """)
                .param("t0", T0)
                .query(String.class)
                .list())
        .containsExactly("1|NETFLIX|NETFLIX|netflix-changed|넷플릭스 화면이 바뀌었다|t|null");
    assertThat(
            db().sql(
                    """
                    SELECT format('%s|%s|%s|%s', id, coalesce(last_error_stage, '-'),
                                  coalesce(last_error_code, '-'),
                                  coalesce(last_collected_at = CAST(:t0 AS timestamptz), false))
                      FROM cowatch_title ORDER BY id
                    """)
                .param("t0", T0)
                .query(String.class)
                .list())
        .as("옛 작품 실패 칸은 지우지 않는다(LD-2)")
        .containsExactly(
            "1|NETFLIX|netflix-changed|t", "2|TMDB|tmdb-failed|f", "3|NETFLIX|netflix-gone|f");
  }

  @Test
  @DisplayName("케이스 7 — 옮긴 뒤에도 회차 링크 칸 넷·옛 넷플릭스 작품 행·옛 제약과 인덱스는 그대로다")
  void keepsLegacyColumns() {
    assertThat(migrate("26").success).isTrue();
    insertRowM(db());
    List<String> episodesBefore = legacyEpisodeLinks();
    List<String> titlesBefore = legacyNetflixTitles();
    List<String> definitionsBefore = legacyDefinitions();

    assertThat(migrate(null).success).isTrue();

    assertThat(legacyEpisodeLinks()).isEqualTo(episodesBefore).hasSize(5);
    assertThat(legacyNetflixTitles()).isEqualTo(titlesBefore).hasSize(4);
    assertThat(legacyDefinitions()).isEqualTo(definitionsBefore).isNotEmpty();
  }

  @Test
  @DisplayName(
      "케이스 8 — 회차 하나에 WAVVE·TVING E12345·NETFLIX 8100a·오프닝 0~0·11~0·(0, null)·−1~5·길이 0·영상과 사라짐 둘 다·출처 없이"
          + " 영상을 넣으면 차례로 provider·format·format·opening×4·runtime·state×2 위반이다")
  void rejectsLinkChecks() {
    Base base = migrateWithBase();
    Map<String, Object> tving = base.tvingLink(base.episode1());

    assertThat(insertLink(with(tving, "provider", "WAVVE")))
        .isEqualTo(check("cowatch_episode_link_provider_check"));
    assertThat(insertLink(with(tving, "video_id", "E12345")))
        .isEqualTo(check("cowatch_episode_link_video_format_check"));
    assertThat(insertLink(with(base.netflixLink(base.episode1()), "video_id", "8100a")))
        .isEqualTo(check("cowatch_episode_link_video_format_check"));
    assertThat(insertLink(interval(tving, "opening", 0, 0)))
        .isEqualTo(check("cowatch_episode_link_opening_check"));
    assertThat(insertLink(interval(tving, "opening", 11, 0)))
        .isEqualTo(check("cowatch_episode_link_opening_check"));
    assertThat(insertLink(interval(tving, "opening", 0, null)))
        .isEqualTo(check("cowatch_episode_link_opening_check"));
    assertThat(insertLink(interval(tving, "opening", -1, 5)))
        .isEqualTo(check("cowatch_episode_link_opening_check"));
    assertThat(insertLink(with(tving, "runtime_sec", 0)))
        .isEqualTo(check("cowatch_episode_link_runtime_check"));
    assertThat(insertLink(with(tving, "gone_video_id", "E003278399")))
        .isEqualTo(check("cowatch_episode_link_state_check"));
    Map<String, Object> sourceless = with(tving, "ott_title_ref", null);
    sourceless.put("link_source", null);
    assertThat(insertLink(sourceless)).isEqualTo(check("cowatch_episode_link_state_check"));
    assertThat(db().sql("SELECT count(*) FROM cowatch_episode_link").query(Long.class).single())
        .isZero();
  }

  @Test
  @DisplayName(
      "케이스 9 — TVING E003278306 1,446초 오프닝 0~11 요약 null·TVING 사라짐 모양·넷플릭스 링크 길이 null은 셋 다 들어간다")
  void acceptsValidLinks() {
    Base base = migrateWithBase();

    Map<String, Object> tving = interval(base.tvingLink(base.episode1()), "opening", 0, 11);
    tving.put("runtime_sec", 1446);
    assertThat(insertLink(tving)).isEqualTo(OK);
    Map<String, Object> gone = base.tvingLink(base.episode2());
    gone.put("video_id", null);
    gone.put("gone_video_id", "E003278307");
    assertThat(insertLink(gone)).isEqualTo(OK);
    assertThat(insertLink(base.netflixLink(base.episode1()))).isEqualTo(OK);
    assertThat(
            db().sql(
                    """
                    SELECT format('%s|%s|%s|%s|%s', provider, coalesce(video_id, '-'),
                                  coalesce(runtime_sec::text, '-'),
                                  coalesce(opening_start_sec || '~' || opening_end_sec, '-'),
                                  coalesce(recap_start_sec::text, '-'))
                      FROM cowatch_episode_link ORDER BY id
                    """)
                .query(String.class)
                .list())
        .containsExactly("TVING|E003278306|1446|0~11|-", "TVING|-|-|-|-", "NETFLIX|81000201|-|-|-");
  }

  @Test
  @DisplayName(
      "케이스 10 — 두 회차에 같은 TVING 영상·한 회차에 TVING 둘은 각각 영상 유일·회차 OTT 유일 위반이고, 한 회차에 NETFLIX와 TVING은"
          + " 들어간다")
  void enforcesLinkUniqueness() {
    Base base = migrateWithBase();
    assertThat(insertLink(base.tvingLink(base.episode1()))).isEqualTo(OK);

    assertThat(insertLink(base.tvingLink(base.episode2())))
        .isEqualTo(SqlOutcome.violation("23505", "cowatch_episode_link_video_id_key"));
    assertThat(insertLink(with(base.tvingLink(base.episode1()), "video_id", "E003278399")))
        .isEqualTo(SqlOutcome.violation("23505", "cowatch_episode_link_episode_provider_key"));
    assertThat(insertLink(base.netflixLink(base.episode1()))).isEqualTo(OK);
  }

  @Test
  @DisplayName("케이스 11 — TVING 링크가 NETFLIX 작품 행을 출처로 가리키면 출처 OTT 외래 키 위반(23503)이다")
  void rejectsCrossProviderSource() {
    Base base = migrateWithBase();

    assertThat(insertLink(with(base.tvingLink(base.episode1()), "ott_title_ref", base.netflix())))
        .isEqualTo(SqlOutcome.violation("23503", "cowatch_episode_link_title_fk"));
  }

  @Test
  @DisplayName(
      "케이스 12 — TVING 판 null·NETFLIX 판 SUB·TVING 판 RAW·같은 작품에 살아 있는 TVING P001336142 두 행은 넷 다 위반이고, 하나를"
          + " 지운 뒤 다시 넣으면 들어간다")
  void enforcesOttTitleRules() {
    Base base = migrateWithBase();
    JdbcTemplate jdbc = jdbc();
    String insert =
        """
        INSERT INTO cowatch_ott_title
            (cowatch_title_id, provider, external_id, found_by, attach_order, version)
        VALUES (?, ?, ?, 'MANUAL', 3, ?)
        """;

    assertThat(SqlOutcome.autocommit(jdbc, insert, base.title(), "TVING", "P009999901", null))
        .isEqualTo(check("cowatch_ott_title_version_check"));
    assertThat(SqlOutcome.autocommit(jdbc, insert, base.title(), "NETFLIX", "80009999", "SUB"))
        .isEqualTo(check("cowatch_ott_title_version_check"));
    assertThat(SqlOutcome.autocommit(jdbc, insert, base.title(), "TVING", "P009999901", "RAW"))
        .isEqualTo(check("cowatch_ott_title_version_check"));
    assertThat(SqlOutcome.autocommit(jdbc, insert, base.title(), "TVING", "P001336142", "SUB"))
        .as("바탕 행이 이미 살아 있는 P001336142")
        .isEqualTo(SqlOutcome.violation("23505", "cowatch_ott_title_title_external_key"));

    db().sql("UPDATE cowatch_ott_title SET deleted_at = now() WHERE id = ?")
        .param(base.tving())
        .update();
    assertThat(SqlOutcome.autocommit(jdbc, insert, base.title(), "TVING", "P001336142", "SUB"))
        .isEqualTo(OK);
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 78 — V28까지 넣은 TVING E 링크는 V29 뒤에도 그대로이고, 영화 M000369589·짧은 옛 코드 M38433은 영상·사라짐"
          + " 둘 다 들어가며 P000000001·M·M0003695890(10자리)·E12345·m000369589는 format 위반이다. 넷플릭스 식은 V27 글자"
          + " 그대로(8100a 위반, 81000201 들어감)")
  void acceptsTvingMovieCode() {
    Base base = migrateWithBase("28");
    assertThat(insertLink(base.tvingLink(base.episode1()))).isEqualTo(OK);
    String before = videoFormatDefinition();

    MigrateResult result = migrate("29");

    assertThat(result.success).isTrue();
    assertThat(result.migrations).extracting(migration -> migration.version).contains("29");
    assertThat(videoFormatDefinition())
        .as("TVING 식만 E 9자리 → E 9자리·M 1~9자리, 넷플릭스 식과 칸 짜임은 그대로")
        .isEqualTo(before.replace("'^E[0-9]{9}$'", "'^(E[0-9]{9}|M[0-9]{1,9})$'"))
        .doesNotContain("'^E[0-9]{9}$'");
    assertThat(
            db().sql("SELECT video_id FROM cowatch_episode_link WHERE provider = 'TVING'")
                .query(String.class)
                .list())
        .containsExactly("E003278306");

    Movie movie = insertMovie(12_429, "M000369589");
    Map<String, Object> link = with(base.tvingLink(movie.episode()), "ott_title_ref", movie.row());
    for (String malformed : List.of("P000000001", "M", "M0003695890", "E12345", "m000369589")) {
      assertThat(insertLink(with(link, "video_id", malformed)))
          .as(malformed)
          .isEqualTo(check("cowatch_episode_link_video_format_check"));
      Map<String, Object> gone = with(link, "video_id", null);
      gone.put("gone_video_id", malformed);
      gone.put("link_source", "MANUAL");
      assertThat(insertLink(gone))
          .as("사라짐 " + malformed)
          .isEqualTo(check("cowatch_episode_link_video_format_check"));
    }
    assertThat(insertLink(with(base.netflixLink(base.episode2()), "video_id", "8100a")))
        .isEqualTo(check("cowatch_episode_link_video_format_check"));

    Map<String, Object> movieLink = with(link, "video_id", "M000369589");
    movieLink.put("link_source", "MANUAL");
    movieLink.put("runtime_sec", 6_840);
    assertThat(insertLink(movieLink)).isEqualTo(OK);
    db().sql(
            """
            UPDATE cowatch_episode_link
               SET gone_video_id = video_id, video_id = NULL
             WHERE video_id = 'M000369589'
            """)
        .update();
    Movie volcano = insertMovie(12_430, "M38433");
    Map<String, Object> shortLink =
        with(with(link, "cowatch_episode_id", volcano.episode()), "ott_title_ref", volcano.row());
    shortLink.put("video_id", "M38433");
    shortLink.put("link_source", "MANUAL");
    assertThat(insertLink(shortLink)).as("짧은 옛 영화 코드").isEqualTo(OK);
    assertThat(insertLink(base.netflixLink(base.episode2()))).isEqualTo(OK);
    assertThat(
            db().sql(
                    """
                    SELECT format('%s|%s|%s', provider, coalesce(video_id, '-'),
                                  coalesce(gone_video_id, '-'))
                      FROM cowatch_episode_link ORDER BY id
                    """)
                .query(String.class)
                .list())
        .containsExactly(
            "TVING|E003278306|-", "TVING|-|M000369589", "TVING|M38433|-", "NETFLIX|81000201|-");
  }

  // ── 행 M ──────────────────────────────────────────────────────────────

  private MigrateResult migrateWithRowM() {
    assertThat(migrate("26").success).isTrue();
    insertRowM(db());
    return migrate(null);
  }

  /** V26 모양에 행 M(SPEC §4)을 넣는다 — 작품 1~3, 넷플릭스 작품 행 10~13, 회차 101~105. */
  private static void insertRowM(JdbcClient db) {
    db.sql(
            """
            INSERT INTO cowatch_title
                (id, tmdb_id, last_collected_at, last_error_stage, last_error_code,
                 last_error_message, deleted_at)
            VALUES (1, 41001, CAST(:t0 AS timestamptz), 'NETFLIX', 'netflix-changed',
                    '넷플릭스 화면이 바뀌었다', NULL),
                   (2, 41002, CAST(:t0 AS timestamptz) - interval '1 day', 'TMDB', 'tmdb-failed',
                    'TMDB 응답 없음', NULL),
                   (3, 41003, CAST(:t0 AS timestamptz) - interval '2 days', 'NETFLIX',
                    'netflix-gone', '지운 작품의 실패', now())
            """)
        .param("t0", T0)
        .update();
    db.sql(
            """
            INSERT INTO cowatch_netflix_title
                (id, cowatch_title_id, netflix_title_id, found_by, attach_order, title_mismatch,
                 leftover_video_ids, created_at, deleted_at)
            VALUES (10, 1, 80000010, 'AUTO', 1, false, '{81009991}', '2026-10-01 09:00:00+09',
                    NULL),
                   (11, 1, 80000011, 'MANUAL', 2, true, '{}', '2026-10-02 09:00:00+09',
                    '2026-10-03 09:00:00+09'),
                   (12, 2, 80000012, 'AUTO', 1, false, '{}', '2026-10-04 09:00:00+09', NULL),
                   (13, 3, 80000013, 'AUTO', 1, false, '{}', '2026-10-05 09:00:00+09',
                    '2026-10-06 09:00:00+09')
            """)
        .update();
    db.sql(
            """
            INSERT INTO cowatch_episode
                (id, cowatch_title_id, season_number, episode_number, cumulative_number,
                 tmdb_season_number, tmdb_episode_number, auto_season_number,
                 auto_episode_number, netflix_video_id, netflix_title_ref, link_source,
                 gone_video_id, updated_at, deleted_at)
            VALUES (101, 1, 1, 1, 1, 1, 1, 1, 1, 81001001, 10, 'AUTO', NULL,
                    '2026-10-11 09:00:00+09', NULL),
                   (102, 1, 1, 2, 2, 1, 2, 1, 2, NULL, 10, 'MANUAL', 81001002,
                    '2026-10-12 09:00:00+09', NULL),
                   (103, 1, 1, 3, 3, 1, 3, 1, 3, NULL, NULL, NULL, NULL,
                    '2026-10-13 09:00:00+09', NULL),
                   (104, 3, 1, 1, 1, 1, 1, 1, 1, 81001004, 13, 'AUTO', NULL,
                    '2026-10-14 09:00:00+09', '2026-10-15 09:00:00+09'),
                   (105, 2, 1, 1, 1, 1, 1, 1, 1, 81001004, 12, 'MANUAL', NULL,
                    '2026-10-16 09:00:00+09', NULL)
            """)
        .update();
  }

  private List<String> legacyEpisodeLinks() {
    return db().sql(
            """
            SELECT format('%s|%s|%s|%s|%s|%s', id, netflix_video_id, netflix_title_ref,
                          link_source, gone_video_id, updated_at)
              FROM cowatch_episode ORDER BY id
            """)
        .query(String.class)
        .list();
  }

  private List<String> legacyNetflixTitles() {
    return db().sql("SELECT row_to_json(n)::text FROM cowatch_netflix_title n ORDER BY id")
        .query(String.class)
        .list();
  }

  /** 옛 세 표의 제약 정의와 인덱스 정의. */
  private List<String> legacyDefinitions() {
    return db().sql(
            """
            SELECT conrelid::regclass || '.' || conname || ' ' || pg_get_constraintdef(oid)
              FROM pg_constraint
             WHERE conrelid::regclass::text
                   IN ('cowatch_title', 'cowatch_netflix_title', 'cowatch_episode')
            UNION ALL
            SELECT indexdef FROM pg_indexes
             WHERE tablename IN ('cowatch_title', 'cowatch_netflix_title', 'cowatch_episode')
            ORDER BY 1
            """)
        .query(String.class)
        .list();
  }

  // ── 제약 바탕 행 ──────────────────────────────────────────────────────

  /**
   * 끝까지 적용한 DB의 제약 바탕 — 작품 하나, 회차 둘, 넷플릭스·TVING 작품 행 하나씩.
   *
   * @param title 같이보기 작품 ID
   * @param episode1 1화 회차 ID
   * @param episode2 2화 회차 ID
   * @param netflix 넷플릭스 작품 행 ID
   * @param tving TVING 작품 행 ID({@code P001336142}, 판 SUB)
   */
  private record Base(long title, long episode1, long episode2, long netflix, long tving) {

    Map<String, Object> tvingLink(long episode) {
      return link(episode, "TVING", "E003278306", tving);
    }

    Map<String, Object> netflixLink(long episode) {
      return link(episode, "NETFLIX", "81000201", netflix);
    }

    private static Map<String, Object> link(
        long episode, String provider, String videoId, long source) {
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("cowatch_episode_id", episode);
      row.put("provider", provider);
      row.put("video_id", videoId);
      row.put("ott_title_ref", source);
      row.put("link_source", "AUTO");
      row.put("gone_video_id", null);
      row.put("runtime_sec", null);
      row.put("opening_start_sec", null);
      row.put("opening_end_sec", null);
      row.put("recap_start_sec", null);
      row.put("recap_end_sec", null);
      return row;
    }
  }

  private Base migrateWithBase() {
    return migrateWithBase(null);
  }

  /**
   * @param target 이 버전까지만 적용하고 바탕 행을 넣는다. null이면 끝까지
   */
  private Base migrateWithBase(String target) {
    assertThat(migrate(target).success).isTrue();
    JdbcClient db = db();
    long title =
        db.sql("INSERT INTO cowatch_title (tmdb_id) VALUES (1429) RETURNING id")
            .query(Long.class)
            .single();
    long episode1 = insertEpisode(db, title, 1);
    long episode2 = insertEpisode(db, title, 2);
    long netflix =
        db.sql(
                """
                INSERT INTO cowatch_ott_title
                    (cowatch_title_id, provider, external_id, found_by, attach_order)
                VALUES (?, 'NETFLIX', '80000017', 'AUTO', 1) RETURNING id
                """)
            .param(title)
            .query(Long.class)
            .single();
    long tving =
        db.sql(
                """
                INSERT INTO cowatch_ott_title
                    (cowatch_title_id, provider, external_id, found_by, attach_order, version,
                     bundle_code)
                VALUES (?, 'TVING', 'P001336142', 'MANUAL', 2, 'SUB', 'T100003269') RETURNING id
                """)
            .param(title)
            .query(Long.class)
            .single();
    return new Base(title, episode1, episode2, netflix, tving);
  }

  /**
   * 영화 바탕 — 시즌 1·1화 회차 하나와 TVING 영화 작품 행(FDH-409 SD-40: 외부 ID = 영화 코드, 직접 넣기, 더빙판).
   *
   * @param episode 영화의 회차 ID
   * @param row TVING 작품 행 ID
   */
  private record Movie(long episode, long row) {}

  private Movie insertMovie(long tmdbId, String movieCode) {
    JdbcClient db = db();
    long title =
        db.sql("INSERT INTO cowatch_title (tmdb_id, kind) VALUES (?, 'MOVIE') RETURNING id")
            .param(tmdbId)
            .query(Long.class)
            .single();
    long row =
        db.sql(
                """
                INSERT INTO cowatch_ott_title
                    (cowatch_title_id, provider, external_id, found_by, attach_order, version)
                VALUES (?, 'TVING', ?, 'MANUAL', 1, 'DUB') RETURNING id
                """)
            .params(title, movieCode)
            .query(Long.class)
            .single();
    return new Movie(insertEpisode(db, title, 1), row);
  }

  /** 회차 링크 영상 형식 검사의 정의(정규화된 글자). */
  private String videoFormatDefinition() {
    return db().sql(
            """
            SELECT pg_get_constraintdef(oid) FROM pg_constraint
             WHERE conname = 'cowatch_episode_link_video_format_check'
            """)
        .query(String.class)
        .single();
  }

  private static long insertEpisode(JdbcClient db, long title, int number) {
    return db.sql(
            """
            INSERT INTO cowatch_episode
                (cowatch_title_id, season_number, episode_number, cumulative_number,
                 tmdb_season_number, tmdb_episode_number, auto_season_number,
                 auto_episode_number)
            VALUES (:title, 1, :number, :number, 1, :number, 1, :number) RETURNING id
            """)
        .param("title", title)
        .param("number", number)
        .query(Long.class)
        .single();
  }

  private SqlOutcome insertLink(Map<String, Object> row) {
    return SqlOutcome.autocommit(
        jdbc(),
        """
        INSERT INTO cowatch_episode_link
            (cowatch_episode_id, provider, video_id, ott_title_ref, link_source, gone_video_id,
             runtime_sec, opening_start_sec, opening_end_sec, recap_start_sec, recap_end_sec)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        row.values().toArray());
  }

  private static Map<String, Object> with(Map<String, Object> row, String column, Object value) {
    Map<String, Object> copy = new LinkedHashMap<>(row);
    copy.put(column, value);
    return copy;
  }

  private static Map<String, Object> interval(
      Map<String, Object> row, String name, Integer start, Integer end) {
    Map<String, Object> copy = with(row, name + "_start_sec", start);
    copy.put(name + "_end_sec", end);
    return copy;
  }

  private static SqlOutcome check(String constraint) {
    return SqlOutcome.violation("23514", constraint);
  }

  // ── DB ────────────────────────────────────────────────────────────────

  /**
   * @param target 이 버전까지만 적용한다. null이면 끝까지
   */
  private MigrateResult migrate(String target) {
    var configuration =
        Flyway.configure().dataSource(urlOf(DATABASE), superuserName, superuserPassword);
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load().migrate();
  }

  /** 컨텍스트가 쓰는 {@code yris_cowatch}에 superuser로, 자동 커밋으로 붙는다. */
  private JdbcClient superuser() {
    return JdbcClient.create(dataSource);
  }

  private JdbcClient db() {
    return JdbcClient.create(jdbc());
  }

  private JdbcTemplate jdbc() {
    return new JdbcTemplate(
        new DriverManagerDataSource(urlOf(DATABASE), superuserName, superuserPassword));
  }

  /** 공유 컨테이너 접속 주소에서 DB 이름만 바꾼다. 뒤에 붙은 접속 인자는 그대로 둔다. */
  private String urlOf(String database) {
    int query = sharedUrl.indexOf('?');
    String base = query < 0 ? sharedUrl : sharedUrl.substring(0, query);
    String parameters = query < 0 ? "" : sharedUrl.substring(query);
    return base.substring(0, base.lastIndexOf('/') + 1) + database + parameters;
  }
}
