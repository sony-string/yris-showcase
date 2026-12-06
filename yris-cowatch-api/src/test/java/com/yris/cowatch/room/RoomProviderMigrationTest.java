package com.yris.cowatch.room;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.PostgresDataJpaTest;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 방·편성 OTT 칸(V28)을 새 DB에 직접 적용해 보는 검사. 표시 이름의 {@code 케이스 n}은 {@code
 * yris-docs/story/fdh-409-같이보기-tving-지원/fdh-410-tving-계약-db/spec.md} §4 케이스 표 번호다.
 *
 * <p>공유 컨테이너의 {@code yris_cowatch}는 컨텍스트가 이미 끝까지 적재했으므로 컨테이너 안에 새 DB를 만들어 Flyway를 직접 돌린다({@code
 * RoomSystemMigrationTest}와 같은 방식). 역할은 컨테이너 전체에 하나라 만든 역할은 끝에 지운다.
 */
@PostgresDataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class RoomProviderMigrationTest {

  private static final String DATABASE = "room_provider_migration";
  private static final String ADMIN_API = "admin_api";
  private static final String ROLE_PASSWORD = "room-provider-migration-test";

  /** OTT 칸이 없는 INSERT(옛 쓰기). 틀의 {@code %s} 둘을 비운다. */
  private static final Object[] WITHOUT_PROVIDER = {"", ""};

  /** 방 INSERT 틀 — 옛 cowatch-api 칸. {@code %s} 둘은 더할 칸 이름·값({@link #WITHOUT_PROVIDER}면 옛 쓰기). */
  private static final String INSERT_ROOM =
      """
      INSERT INTO room (room_uid, title, visibility, cowatch_title_id, start_cowatch_episode_id,
                        end_cowatch_episode_id, created_by, host_uid, host_version, status,
                        end_reason, created_at, ended_at, updated_at%s)
      VALUES (?, '기존 방', 'PUBLIC', ?, ?, ?, ?, ?, 0, 'LIVE', NULL, now(), NULL, now()%s)
      """;

  /** 편성 INSERT 틀 — 옛 cowatch-api·admin-api 칸. 시작은 정한 30분 단위 시각, 길이 52분. */
  private static final String INSERT_SLOT =
      """
      INSERT INTO schedule_slot (id, week_start, starts_at, ends_at, cowatch_title_id,
                                 start_cowatch_episode_id, end_cowatch_episode_id%s)
      SELECT ?, date_trunc('week', s AT TIME ZONE 'Asia/Seoul') AT TIME ZONE 'Asia/Seoul',
             s, s + interval '52 minutes', ?, ?, ?%s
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
    superuser().sql("DROP ROLE IF EXISTS " + ADMIN_API).update();
  }

  @Test
  @DisplayName(
      "케이스 15 — V27까지 적용한 DB에 방·편성 행을 하나씩 넣고 끝까지 적용하면 칸은 VARCHAR(16) NOT NULL DEFAULT"
          + " 'NETFLIX'이고 두 행 모두 NETFLIX다")
  void fillsExistingRowsWithNetflix() {
    assertThat(migrate("27").success).isTrue();
    JdbcClient db = client(superuserName, superuserPassword);
    Catalog catalog = insertCatalog(db);
    insertRows(db, catalog, "2026-11-10 12:00:00+09");

    MigrateResult result = migrate(null);
    assertThat(result.success).isTrue();
    assertThat(result.migrations).extracting(migration -> migration.version).contains("28");

    assertThat(
            db.sql(
                    """
                    SELECT format('%s %s(%s) nullable=%s default=%s', table_name, data_type,
                                  character_maximum_length, is_nullable, column_default)
                      FROM information_schema.columns
                     WHERE column_name = 'provider'
                       AND table_name IN ('room', 'schedule_slot')
                     ORDER BY table_name
                    """)
                .query(String.class)
                .list())
        .containsExactly(
            "room character varying(16) nullable=NO default='NETFLIX'::character varying",
            "schedule_slot character varying(16) nullable=NO default='NETFLIX'::character varying");
    assertThat(providers(db)).containsExactly("NETFLIX", "NETFLIX");
  }

  @Test
  @DisplayName("케이스 16 — V28 DB에 provider를 빼고 두 표에 넣으면(옛 태스크·옛 admin-api) 둘 다 NETFLIX다")
  void oldWritersGetNetflix() {
    assertThat(migrate(null).success).isTrue();
    JdbcClient db = client(superuserName, superuserPassword);
    Catalog catalog = insertCatalog(db);

    insertRows(db, catalog, "2026-11-10 12:00:00+09");

    assertThat(providers(db)).containsExactly("NETFLIX", "NETFLIX");
  }

  @Test
  @DisplayName(
      "케이스 17 — provider WAVVE는 두 표 모두 CHECK 위반, admin_api의 편성 provider UPDATE는 거부, 편성 TVING INSERT는"
          + " 된다")
  void enforcesProviderRulesAndGrants() {
    superuser()
        .sql("CREATE ROLE " + ADMIN_API + " LOGIN PASSWORD '" + ROLE_PASSWORD + "'")
        .update();
    assertThat(migrate(null).success).isTrue();
    JdbcClient owner = client(superuserName, superuserPassword);
    Catalog catalog = insertCatalog(owner);
    UUID user = UUID.randomUUID();

    assertThat(
            outcome(
                () ->
                    owner
                        .sql(INSERT_ROOM.formatted(provider("'WAVVE'")))
                        .params(
                            UUID.randomUUID(),
                            catalog.title(),
                            catalog.episode(),
                            catalog.episode(),
                            user,
                            user)
                        .update()))
        .isEqualTo("23514 ck_room_provider");
    assertThat(
            outcome(
                () ->
                    owner
                        .sql(INSERT_SLOT.formatted(provider("'WAVVE'")))
                        .params(
                            UUID.randomUUID(),
                            catalog.title(),
                            catalog.episode(),
                            catalog.episode(),
                            "2026-11-10 12:00:00+09")
                        .update()))
        .isEqualTo("23514 ck_schedule_slot_provider");

    JdbcClient admin = client(ADMIN_API, ROLE_PASSWORD);
    UUID slot = UUID.randomUUID();
    assertThat(
            outcome(
                () ->
                    admin
                        .sql(INSERT_SLOT.formatted(provider("'TVING'")))
                        .params(
                            slot,
                            catalog.title(),
                            catalog.episode(),
                            catalog.episode(),
                            "2026-11-10 13:00:00+09")
                        .update()))
        .as("편성 TVING INSERT")
        .isEqualTo("ok");
    assertThat(
            outcome(
                () ->
                    admin
                        .sql("UPDATE schedule_slot SET provider = 'NETFLIX' WHERE id = ?")
                        .param(slot)
                        .update()))
        .as("편성 provider UPDATE(V21 열 단위 권한 밖)")
        .isEqualTo("42501 -");
    assertThat(
            owner
                .sql("SELECT provider FROM schedule_slot WHERE id = :slot")
                .param("slot", slot)
                .query(String.class)
                .list())
        .containsExactly("TVING");
  }

  /** INSERT 틀에 더할 OTT 칸 이름·값. */
  private static Object[] provider(String value) {
    return new Object[] {", provider", ", " + value};
  }

  /** 작품 하나·회차 하나 — 편성 외래 키 대상. */
  private record Catalog(long title, long episode) {}

  private static Catalog insertCatalog(JdbcClient db) {
    long title =
        db.sql("INSERT INTO cowatch_title (tmdb_id) VALUES (1429) RETURNING id")
            .query(Long.class)
            .single();
    long episode =
        db.sql(
                """
                INSERT INTO cowatch_episode (cowatch_title_id, season_number, episode_number,
                                             cumulative_number, tmdb_season_number,
                                             tmdb_episode_number, auto_season_number,
                                             auto_episode_number)
                VALUES (?, 1, 1, 1, 1, 1, 1, 1) RETURNING id
                """)
            .param(title)
            .query(Long.class)
            .single();
    return new Catalog(title, episode);
  }

  /** 방·편성을 하나씩, OTT 칸 없이 넣는다. */
  private static void insertRows(JdbcClient db, Catalog catalog, String slotStartsAt) {
    UUID user = UUID.randomUUID();
    db.sql(INSERT_ROOM.formatted(WITHOUT_PROVIDER))
        .params(
            UUID.randomUUID(), catalog.title(), catalog.episode(), catalog.episode(), user, user)
        .update();
    db.sql(INSERT_SLOT.formatted(WITHOUT_PROVIDER))
        .params(
            UUID.randomUUID(), catalog.title(), catalog.episode(), catalog.episode(), slotStartsAt)
        .update();
  }

  /** 방·편성 순의 OTT. */
  private static List<String> providers(JdbcClient db) {
    return db.sql(
            """
            SELECT provider FROM (
              SELECT 1 AS o, provider FROM room
              UNION ALL SELECT 2, provider FROM schedule_slot) t
             ORDER BY o
            """)
        .query(String.class)
        .list();
  }

  /** 문장 결과 — 성공이면 {@code ok}, 실패면 {@code SQLSTATE 제약이름}(이름이 없으면 {@code -}). */
  private static String outcome(Runnable statement) {
    try {
      statement.run();
      return "ok";
    } catch (DataAccessException e) {
      Throwable cause = e;
      while (cause != null && !(cause instanceof SQLException)) {
        cause = cause.getCause();
      }
      if (!(cause instanceof SQLException sql)) {
        throw e;
      }
      String constraint = null;
      if (sql instanceof PSQLException psql && psql.getServerErrorMessage() != null) {
        constraint = psql.getServerErrorMessage().getConstraint();
      }
      return sql.getSQLState() + " " + (constraint == null ? "-" : constraint);
    }
  }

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

  private JdbcClient client(String user, String password) {
    return JdbcClient.create(new DriverManagerDataSource(urlOf(DATABASE), user, password));
  }

  /** 공유 컨테이너 접속 주소에서 DB 이름만 바꾼다. 뒤에 붙은 접속 인자는 그대로 둔다. */
  private String urlOf(String database) {
    int query = sharedUrl.indexOf('?');
    String base = query < 0 ? sharedUrl : sharedUrl.substring(0, query);
    String parameters = query < 0 ? "" : sharedUrl.substring(query);
    return base.substring(0, base.lastIndexOf('/') + 1) + database + parameters;
  }
}
