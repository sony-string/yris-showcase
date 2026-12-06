package com.yris.cowatch.catalog;

import static com.yris.cowatch.catalog.SqlOutcome.OK;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.PostgresDataJpaTest;
import java.util.List;
import java.util.UUID;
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
 * 쿠팡플레이 OTT 값(V30, yris-cowatch-extension#66)을 새 DB에 직접 적용해 보는 검사.
 *
 * <p>V30은 V27·V28의 OTT 값 CHECK 다섯과 영상 코드 형식 CHECK만 넓힌다(TVING 식은 V29 영화 코드 그대로). 공유 컨테이너의 {@code
 * yris_cowatch}는 컨텍스트가 이미 끝까지 적재했으므로 컨테이너 안에 새 DB를 만든다({@code OttLinkMigrationTest}와 같은 방식).
 */
@PostgresDataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CoupangPlayMigrationTest {

  private static final String DATABASE = "coupang_play_migration";

  /** 쿠팡 주술회전 작품 UUID(PoC 실측). */
  private static final String TITLE_UUID = "84b84af0-277f-4e7f-b936-11c5825c005d";

  /** 쿠팡 주술회전 2기 1화 UUID(PoC 실측). */
  private static final String VIDEO_UUID = "21d1ec6a-7c50-402e-acda-8bf722bf65af";

  private static final String INSERT_OTT_TITLE =
      """
      INSERT INTO cowatch_ott_title
          (cowatch_title_id, provider, external_id, found_by, attach_order, version)
      VALUES (?, ?, ?, 'MANUAL', ?, ?) RETURNING id
      """;

  private static final String INSERT_LINK =
      """
      INSERT INTO cowatch_episode_link
          (cowatch_episode_id, provider, video_id, ott_title_ref, link_source, gone_video_id,
           runtime_sec)
      VALUES (?, ?, ?, ?, ?, ?, ?)
      """;

  private static final String INSERT_ROOM =
      """
      INSERT INTO room (room_uid, title, visibility, cowatch_title_id, start_cowatch_episode_id,
                        end_cowatch_episode_id, created_by, host_uid, host_version, status,
                        end_reason, created_at, ended_at, updated_at, provider)
      VALUES (?, '기존 방', 'PUBLIC', ?, ?, ?, ?, ?, 0, 'LIVE', NULL, now(), NULL, now(), ?)
      """;

  private static final String INSERT_SLOT =
      """
      INSERT INTO schedule_slot (id, week_start, starts_at, ends_at, cowatch_title_id,
                                 start_cowatch_episode_id, end_cowatch_episode_id, provider)
      SELECT ?, date_trunc('week', s AT TIME ZONE 'Asia/Seoul') AT TIME ZONE 'Asia/Seoul',
             s, s + interval '52 minutes', ?, ?, ?, ?
        FROM CAST(? AS timestamptz) AS s
      """;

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
  @DisplayName("V29 DB의 넷플릭스·TVING 행(작품 행·링크·실패·방·편성)은 V30 뒤에도 그대로이고, OTT 값 CHECK 다섯은 세 값을 받는다")
  void keepsExistingRowsAndWidensChecks() {
    assertThat(migrate("29").success).isTrue();
    Base base = insertBase();
    long tving = insertOttTitle(base.title(), "TVING", "P001336142", 2, "SUB");
    assertThat(insertLink(base.episode1(), "TVING", "E003278306", tving, null, 1446)).isEqualTo(OK);
    db().sql(
            """
            INSERT INTO cowatch_title_ott_status (cowatch_title_id, provider, last_collected_at)
            VALUES (?, 'TVING', now())
            """)
        .param(base.title())
        .update();
    assertThat(insertRoomRows(base, "TVING")).containsOnly(OK);
    List<String> before = snapshot();

    MigrateResult result = migrate(null);

    assertThat(result.success).isTrue();
    assertThat(result.migrations).extracting(migration -> migration.version).contains("30");
    assertThat(snapshot()).isEqualTo(before);
    assertThat(
            db().sql(
                    """
                    SELECT conname FROM pg_constraint
                     WHERE conname IN ('cowatch_ott_title_provider_check',
                                       'cowatch_episode_link_provider_check',
                                       'cowatch_title_ott_status_provider_check',
                                       'ck_room_provider', 'ck_schedule_slot_provider',
                                       'cowatch_episode_link_video_format_check')
                       AND pg_get_constraintdef(oid) LIKE '%COUPANG_PLAY%'
                     ORDER BY conname
                    """)
                .query(String.class)
                .list())
        .containsExactly(
            "ck_room_provider",
            "ck_schedule_slot_provider",
            "cowatch_episode_link_provider_check",
            "cowatch_episode_link_video_format_check",
            "cowatch_ott_title_provider_check",
            "cowatch_title_ott_status_provider_check");
  }

  @Test
  @DisplayName(
      "쿠팡 작품 행은 판 NULL만 들어가고(SUB면 판 위반), 소문자 UUID 링크·사라짐 모양은 들어가며, 대문자 UUID·TVING 코드·쿠팡 UUID를 단 TVING"
          + " 링크는 형식 위반이다")
  void enforcesCoupangPlayLinkRules() {
    assertThat(migrate(null).success).isTrue();
    Base base = insertBase();

    assertThat(
            SqlOutcome.autocommit(
                jdbc(), INSERT_OTT_TITLE, base.title(), "COUPANG_PLAY", TITLE_UUID, 3, "SUB"))
        .isEqualTo(check("cowatch_ott_title_version_check"));
    long coupang = insertOttTitle(base.title(), "COUPANG_PLAY", TITLE_UUID, 3, null);
    long tving = insertOttTitle(base.title(), "TVING", "P001336142", 2, "SUB");

    assertThat(
            insertLink(
                base.episode1(), "COUPANG_PLAY", VIDEO_UUID.toUpperCase(), coupang, null, 1440))
        .isEqualTo(check("cowatch_episode_link_video_format_check"));
    assertThat(insertLink(base.episode1(), "COUPANG_PLAY", "E003278306", coupang, null, 1440))
        .isEqualTo(check("cowatch_episode_link_video_format_check"));
    assertThat(insertLink(base.episode1(), "TVING", VIDEO_UUID, tving, null, 1446))
        .isEqualTo(check("cowatch_episode_link_video_format_check"));
    assertThat(insertLink(base.episode1(), "COUPANG_PLAY", VIDEO_UUID, tving, null, 1440))
        .isEqualTo(SqlOutcome.violation("23503", "cowatch_episode_link_title_fk"));

    assertThat(insertLink(base.episode1(), "COUPANG_PLAY", VIDEO_UUID, coupang, null, 1440))
        .isEqualTo(OK);
    assertThat(
            insertLink(
                base.episode2(),
                "COUPANG_PLAY",
                null,
                coupang,
                "c0c0a000-0000-4000-8000-000000000002",
                null))
        .isEqualTo(OK);
    assertThat(insertLink(base.episode1(), "TVING", "E003278306", tving, null, 1446))
        .as("한 회차에 TVING과 쿠팡플레이")
        .isEqualTo(OK);
    assertThat(insertLink(base.episode2(), "TVING", "M38433", tving, null, 5400))
        .as("V29 TVING 영화 코드(M + 1~9자리)는 V30 뒤에도 들어간다")
        .isEqualTo(OK);
    assertThat(
            db().sql(
                    """
                    SELECT format('%s|%s|%s|%s', provider, coalesce(video_id, '-'),
                                  coalesce(gone_video_id, '-'), coalesce(runtime_sec::text, '-'))
                      FROM cowatch_episode_link ORDER BY id
                    """)
                .query(String.class)
                .list())
        .containsExactly(
            "NETFLIX|81000201|-|-",
            "COUPANG_PLAY|" + VIDEO_UUID + "|-|1440",
            "COUPANG_PLAY|-|c0c0a000-0000-4000-8000-000000000002|-",
            "TVING|E003278306|-|1446",
            "TVING|M38433|-|5400");
  }

  @Test
  @DisplayName("방·편성에 COUPANG_PLAY는 들어가고 COUPANG은 두 표 모두 CHECK 위반이다")
  void acceptsCoupangPlayRooms() {
    assertThat(migrate(null).success).isTrue();
    Base base = insertBase();

    assertThat(insertRoomRows(base, "COUPANG"))
        .containsExactly(check("ck_room_provider"), check("ck_schedule_slot_provider"));
    assertThat(insertRoomRows(base, "COUPANG_PLAY")).containsOnly(OK);
    assertThat(
            db().sql(
                    """
                    SELECT provider FROM room
                    UNION ALL SELECT provider FROM schedule_slot
                    """)
                .query(String.class)
                .list())
        .containsExactly("COUPANG_PLAY", "COUPANG_PLAY");
  }

  // ── 바탕 행 ───────────────────────────────────────────────────────────

  /** 작품 하나, 회차 둘, 넷플릭스 작품 행 하나와 그 링크 하나. */
  private record Base(long title, long episode1, long episode2) {}

  private Base insertBase() {
    JdbcClient db = db();
    long title =
        db.sql("INSERT INTO cowatch_title (tmdb_id) VALUES (95479) RETURNING id")
            .query(Long.class)
            .single();
    long episode1 = insertEpisode(db, title, 1);
    long episode2 = insertEpisode(db, title, 2);
    long netflix = insertOttTitle(title, "NETFLIX", "80000017", 1, null);
    assertThat(insertLink(episode1, "NETFLIX", "81000201", netflix, null, null)).isEqualTo(OK);
    return new Base(title, episode1, episode2);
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

  private long insertOttTitle(
      long title, String provider, String externalId, int order, String version) {
    return db().sql(INSERT_OTT_TITLE)
        .params(title, provider, externalId, order, version)
        .query(Long.class)
        .single();
  }

  private SqlOutcome insertLink(
      long episode,
      String provider,
      String videoId,
      long source,
      String goneVideoId,
      Integer runtimeSec) {
    return SqlOutcome.autocommit(
        jdbc(), INSERT_LINK, episode, provider, videoId, source, "AUTO", goneVideoId, runtimeSec);
  }

  /** 방·편성을 하나씩 같은 OTT로 넣어 본다 — 결과는 그 순서. */
  private List<SqlOutcome> insertRoomRows(Base base, String provider) {
    UUID user = UUID.randomUUID();
    JdbcTemplate jdbc = jdbc();
    return List.of(
        SqlOutcome.autocommit(
            jdbc,
            INSERT_ROOM,
            UUID.randomUUID(),
            base.title(),
            base.episode1(),
            base.episode1(),
            user,
            user,
            provider),
        SqlOutcome.autocommit(
            jdbc,
            INSERT_SLOT,
            UUID.randomUUID(),
            base.title(),
            base.episode1(),
            base.episode1(),
            provider,
            "2026-11-17 12:00:00+09"));
  }

  /** OTT 칸이 있는 다섯 표의 행 전부 — 표 이름과 행 글자. */
  private List<String> snapshot() {
    return db().sql(
            """
            SELECT 'ott_title ' || t::text FROM cowatch_ott_title t
            UNION ALL SELECT 'link ' || l::text FROM cowatch_episode_link l
            UNION ALL SELECT 'status ' || s::text FROM cowatch_title_ott_status s
            UNION ALL SELECT 'room ' || r.room_uid || ' ' || r.provider FROM room r
            UNION ALL SELECT 'slot ' || s.id || ' ' || s.provider FROM schedule_slot s
            ORDER BY 1
            """)
        .query(String.class)
        .list();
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
