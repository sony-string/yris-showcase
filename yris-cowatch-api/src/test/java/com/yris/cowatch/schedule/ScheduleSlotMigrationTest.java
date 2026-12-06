package com.yris.cowatch.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.yris.cowatch.testsupport.PostgresDataJpaTest;
import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 편성표 표(V21)를 운영 모양 DB에 적용해 보는 검사 — superuser가 아닌 {@code cowatch_api}가 확장 없이 겹침 배제 제약을 만들고, {@code
 * admin_api}는 읽기·넣기와 취소 두 칸({@code cancelled_at}·{@code updated_at}) 고치기만 받는다(편성표 계약 「admin-api가 따를
 * 것」).
 *
 * <p>역할은 컨테이너 전체에 하나라 끝에 지운다 — 남겨 두면 뒤에 도는 마이그레이션 검사가 역할 유무에 따라 갈린다.
 */
@PostgresDataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ScheduleSlotMigrationTest {

  private static final String DATABASE = "schedule_slot_migration";
  private static final String COWATCH_API = "cowatch_api";
  private static final String ADMIN_API = "admin_api";
  private static final String ROLE_PASSWORD = "schedule-slot-migration-test";
  private static final String INSUFFICIENT_PRIVILEGE = "42501";

  /** 공유 컨테이너는 빈이 아니라 접속 속성으로만 들어온다(testFixtures {@code TestcontainersConfiguration}). */
  @Value("${spring.datasource.url}")
  private String sharedUrl;

  @Value("${spring.datasource.username}")
  private String superuserName;

  @Value("${spring.datasource.password}")
  private String superuserPassword;

  @Autowired private DataSource dataSource;

  @Test
  @DisplayName(
      "cowatch_api가 끝까지 적용하면 티어표(V20) 다음에 편성표(V21)가 들고, admin_api는 편성표를 읽고·넣고·취소 두 칸만 고칠 수 있다 — 시작 시각 고치기·지우기는 거부")
  void grantsAdminReadInsertAndCancel() {
    FreshDatabase db = new FreshDatabase(DATABASE, sharedUrl, dataSource);
    JdbcClient superuser = db.superuser();
    try {
      superuser
          .sql("CREATE ROLE " + COWATCH_API + " LOGIN PASSWORD '" + ROLE_PASSWORD + "'")
          .update();
      superuser
          .sql("CREATE ROLE " + ADMIN_API + " LOGIN PASSWORD '" + ROLE_PASSWORD + "'")
          .update();
      // 운영 DB 부트스트랩 흉내 — DB는 superuser 소유, cowatch_api는 DB 전권과 public 스키마 전권만 받는다.
      db.create();
      superuser.sql("GRANT ALL PRIVILEGES ON DATABASE " + DATABASE + " TO " + COWATCH_API).update();
      JdbcClient.create(db.dataSource(superuserName, superuserPassword))
          .sql("GRANT ALL ON SCHEMA public TO " + COWATCH_API)
          .update();

      MigrateResult result = db.migrate(COWATCH_API, ROLE_PASSWORD);
      assertThat(result.success).isTrue();
      assertThat(result.migrations)
          .extracting(migration -> migration.version)
          .containsSubsequence("20", "21");

      JdbcClient owner = JdbcClient.create(db.dataSource(COWATCH_API, ROLE_PASSWORD));
      assertThat(
              owner
                  .sql(
                      """
                      SELECT privilege_type FROM information_schema.role_table_grants
                       WHERE table_name = 'schedule_slot' AND grantee = 'admin_api'
                      """)
                  .query(String.class)
                  .list())
          .as("표 단위 권한")
          .containsExactlyInAnyOrder("SELECT", "INSERT");
      assertThat(
              owner
                  .sql(
                      """
                      SELECT column_name FROM information_schema.column_privileges
                       WHERE table_name = 'schedule_slot' AND grantee = 'admin_api'
                         AND privilege_type = 'UPDATE'
                      """)
                  .query(String.class)
                  .list())
          .as("칸 단위 UPDATE 권한 — V22의 discord_event_id는 cowatch-api만 쓴다")
          .containsExactlyInAnyOrder("cancelled_at", "updated_at");
      assertThat(
              owner
                  .sql(
                      """
                      SELECT privilege_type FROM information_schema.role_table_grants
                       WHERE table_name = 'discord_config' AND grantee = 'admin_api'
                      """)
                  .query(String.class)
                  .list())
          .as("디스코드 설정 표 권한(V22)")
          .containsExactlyInAnyOrder("SELECT", "UPDATE");
      assertThat(
              owner
                  .sql("SELECT extname FROM pg_extension WHERE extname = 'btree_gist'")
                  .query(String.class)
                  .list())
          .as("btree_gist 없이 만든다")
          .isEmpty();

      long title =
          owner
              .sql("INSERT INTO cowatch_title (tmdb_id) VALUES (1) RETURNING id")
              .query(Long.class)
              .single();
      long episode =
          owner
              .sql(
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

      JdbcClient admin = JdbcClient.create(db.dataSource(ADMIN_API, ROLE_PASSWORD));
      // 운영 편성 넣기 — 계약 「운영 편성 넣기」 꼴(만든·고친 시각은 기본값). 시작은 지금부터 2시간 뒤의 30분 단위.
      UUID id = UUID.randomUUID();
      assertThat(
              admin
                  .sql(
                      """
                      WITH s AS (
                        SELECT to_timestamp(ceil(extract(epoch FROM now()) / 1800) * 1800)
                               + interval '2 hours' AS starts_at)
                      INSERT INTO schedule_slot (id, week_start, starts_at, ends_at,
                                                 cowatch_title_id, start_cowatch_episode_id,
                                                 end_cowatch_episode_id, scheduled_by, room_uid,
                                                 cancelled_at)
                      SELECT :id,
                             date_trunc('week', starts_at AT TIME ZONE 'Asia/Seoul')
                               AT TIME ZONE 'Asia/Seoul',
                             starts_at, starts_at + interval '52 minutes', :title, :episode,
                             :episode, NULL, NULL, NULL
                        FROM s
                      """)
                  .param("id", id)
                  .param("title", title)
                  .param("episode", episode)
                  .update())
          .isEqualTo(1);
      assertThat(
              admin
                  .sql("SELECT count(*) FROM schedule_slot WHERE id = :id")
                  .param("id", id)
                  .query(Long.class)
                  .single())
          .isEqualTo(1);

      assertThat(
              sqlStateOf(
                  () ->
                      admin
                          .sql(
                              "UPDATE schedule_slot SET starts_at = starts_at + interval '30 minutes'"
                                  + " WHERE id = :id")
                          .param("id", id)
                          .update()))
          .as("시작 시각 고치기")
          .isEqualTo(INSUFFICIENT_PRIVILEGE);
      assertThat(
              sqlStateOf(
                  () ->
                      admin
                          .sql(
                              "UPDATE schedule_slot SET room_uid = gen_random_uuid()"
                                  + " WHERE id = :id")
                          .param("id", id)
                          .update()))
          .as("방 잇기")
          .isEqualTo(INSUFFICIENT_PRIVILEGE);
      assertThat(
              sqlStateOf(
                  () ->
                      admin
                          .sql("DELETE FROM schedule_slot WHERE id = :id")
                          .param("id", id)
                          .update()))
          .as("지우기")
          .isEqualTo(INSUFFICIENT_PRIVILEGE);

      // 운영 편성 지우기 — 계약의 취소 문장 그대로.
      String cancel =
          """
          UPDATE schedule_slot
             SET cancelled_at = now(), updated_at = now()
           WHERE id = :id
             AND scheduled_by IS NULL
             AND cancelled_at IS NULL
             AND room_uid IS NULL
             AND starts_at > now() + interval '1 hour'
          """;
      assertThat(admin.sql(cancel).param("id", id).update()).isEqualTo(1);
      assertThat(admin.sql(cancel).param("id", id).update()).as("이미 취소됨").isZero();
    } finally {
      db.drop();
      superuser.sql("DROP ROLE IF EXISTS " + ADMIN_API).update();
      superuser.sql("DROP ROLE IF EXISTS " + COWATCH_API).update();
    }
  }

  /** 문장이 실패한 SQLSTATE — 성공하면 테스트가 실패한다. */
  private static String sqlStateOf(Runnable statement) {
    try {
      statement.run();
    } catch (RuntimeException e) {
      for (Throwable cause = e; cause != null; cause = cause.getCause()) {
        if (cause instanceof SQLException sql && sql.getSQLState() != null) {
          return sql.getSQLState();
        }
      }
      return null;
    }
    return fail("문장이 성공했다");
  }
}
