package com.yris.cowatch.room;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.PostgresDataJpaTest;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 봇이 연 방 칸(V15)을 새 DB에 직접 적용해 보는 검사. 표시 이름의 {@code 케이스 n}은 {@code
 * yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md} §4 케이스 표 번호다.
 *
 * <p>공유 컨테이너의 {@code yris_cowatch}는 컨텍스트가 이미 끝까지 적재했으므로, 앞 버전까지만 적용한 표에 행을 넣어 두려면 컨테이너 안에 새 DB를 만들어
 * Flyway를 직접 돌려야 한다. {@code CREATE DATABASE}는 트랜잭션 안에서 돌지 않으므로 테스트 트랜잭션을 끈다. 만든 DB와 역할은 끝에 지운다 —
 * 역할은 컨테이너 전체에 하나라 남겨 두면 뒤에 도는 마이그레이션 검사가 역할 유무에 따라 갈린다({@code CatalogMigrationTest}와 같은 방식).
 */
@PostgresDataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class RoomSystemMigrationTest {

  private static final String COWATCH_API = "cowatch_api";
  private static final String ADMIN_API = "admin_api";
  private static final String ROLE_PASSWORD = "room-system-migration-test";

  /** {@code RoomFixtureRepository}의 열린 공개방 INSERT와 같은 칸 — 봇이 연 방 칸을 모르는 쓰기다. */
  private static final String INSERT_WITHOUT_SYSTEM_COLUMN =
      """
      INSERT INTO room (room_uid, title, visibility, cowatch_title_id, start_cowatch_episode_id,
                        end_cowatch_episode_id, created_by, host_uid, host_version, status,
                        end_reason, created_at, ended_at, updated_at)
      VALUES (?, '기존 방', 'PUBLIC', 17, 4127, 4138, ?, ?, 0, 'LIVE', NULL, now(), NULL, now())
      """;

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
      "케이스 44 — 빈 DB에 전부 적용하면 room.created_by_system은 boolean NOT NULL DEFAULT false에 칸 주석이 있고"
          + " bot_account 표는 없다")
  void addsSystemColumnAndDropsBotList() {
    String database = "room_system_migration_empty";
    superuser().sql("CREATE DATABASE " + database).update();
    try {
      MigrateResult result = migrate(database, superuserName, superuserPassword, null);
      assertThat(result.success).isTrue();
      assertThat(result.migrations).extracting(migration -> migration.version).contains("15");

      JdbcClient db = client(database, superuserName, superuserPassword);
      assertThat(
              db.sql(
                      """
                      SELECT format('%s nullable=%s default=%s', data_type, is_nullable,
                                    column_default)
                        FROM information_schema.columns
                       WHERE table_name = 'room' AND column_name = 'created_by_system'
                      """)
                  .query(String.class)
                  .list())
          .containsExactly("boolean nullable=NO default=false");
      assertThat(
              db.sql(
                      """
                      SELECT col_description('room'::regclass, attnum) FROM pg_attribute
                       WHERE attrelid = 'room'::regclass AND attname = 'created_by_system'
                      """)
                  .query(String.class)
                  .single())
          .as("칸 주석")
          .contains("봇이 연 방");
      assertThat(db.sql("SELECT to_regclass('bot_account') IS NULL").query(Boolean.class).single())
          .as("bot_account 표 없음")
          .isTrue();
    } finally {
      dropDatabase(database);
    }
  }

  @Test
  @DisplayName(
      "케이스 45 — cowatch_api가 V14까지 적용한 DB에 방 행·봇 계정 행이 있을 때 나머지를 적용하면 성공하고 기존 방 행은 거짓,"
          + " bot_account 표는 없다")
  void migratesExistingRowsAndDropsFilledBotList() {
    String database = "room_system_migration_existing";
    try {
      superuser()
          .sql("CREATE ROLE " + COWATCH_API + " LOGIN PASSWORD '" + ROLE_PASSWORD + "'")
          .update();
      // 운영 모양 — V14가 admin_api에 봇 계정 표 권한을 준 상태에서 지운다.
      superuser()
          .sql("CREATE ROLE " + ADMIN_API + " LOGIN PASSWORD '" + ROLE_PASSWORD + "'")
          .update();
      bootstrap(database);
      assertThat(migrate(database, COWATCH_API, ROLE_PASSWORD, "14").success).isTrue();
      JdbcClient owner = client(database, COWATCH_API, ROLE_PASSWORD);
      UUID roomUid = UUID.fromString("0192b3c4-5d6e-7f80-9a1b-2c3d4e5f6a7b");
      UUID host = UUID.fromString("00000000-0000-7000-8000-000000000001");
      owner.sql(INSERT_WITHOUT_SYSTEM_COLUMN).params(roomUid, host, host).update();
      owner.sql("INSERT INTO bot_account (user_id) VALUES (?)").param(host).update();

      MigrateResult result = migrate(database, COWATCH_API, ROLE_PASSWORD, null);
      assertThat(result.success).isTrue();
      assertThat(result.migrations).extracting(migration -> migration.version).contains("15");

      assertThat(
              owner
                  .sql("SELECT created_by_system FROM room WHERE room_uid = ?")
                  .param(roomUid)
                  .query(Boolean.class)
                  .single())
          .as("기존 방 행은 거짓")
          .isFalse();
      assertThat(
              owner.sql("SELECT to_regclass('bot_account') IS NULL").query(Boolean.class).single())
          .as("bot_account 표 없음")
          .isTrue();
    } finally {
      dropDatabase(database);
      superuser().sql("DROP ROLE IF EXISTS " + ADMIN_API).update();
      superuser().sql("DROP ROLE IF EXISTS " + COWATCH_API).update();
    }
  }

  @Test
  @DisplayName("케이스 46 — 봇이 연 방 칸 없이 넣은 방 행(RoomFixtureRepository 모양)은 거짓이다")
  void insertWithoutColumnIsFalse() {
    String database = "room_system_migration_insert";
    superuser().sql("CREATE DATABASE " + database).update();
    try {
      assertThat(migrate(database, superuserName, superuserPassword, null).success).isTrue();
      JdbcClient db = client(database, superuserName, superuserPassword);
      UUID roomUid = UUID.fromString("0192b3c4-5d6e-7f80-9a1b-2c3d4e5f6a7c");
      UUID host = UUID.fromString("00000000-0000-7000-8000-000000000002");

      db.sql(INSERT_WITHOUT_SYSTEM_COLUMN).params(roomUid, host, host).update();

      assertThat(
              db.sql("SELECT created_by_system FROM room WHERE room_uid = ?")
                  .param(roomUid)
                  .query(Boolean.class)
                  .single())
          .isFalse();
    } finally {
      dropDatabase(database);
    }
  }

  /**
   * 운영 DB 부트스트랩(인프라가 손으로 돌리는 SQL)을 흉내 낸다 — DB는 superuser 소유, {@code cowatch_api}는 superuser가 아니고 DB
   * 전권과 public 스키마 전권만 받는다.
   */
  private void bootstrap(String database) {
    superuser().sql("CREATE DATABASE " + database).update();
    superuser().sql("GRANT ALL PRIVILEGES ON DATABASE " + database + " TO " + COWATCH_API).update();
    client(database, superuserName, superuserPassword)
        .sql("GRANT ALL ON SCHEMA public TO " + COWATCH_API)
        .update();
  }

  /**
   * @param target 이 버전까지만 적용한다. null이면 끝까지
   */
  private MigrateResult migrate(String database, String user, String password, String target) {
    var configuration = Flyway.configure().dataSource(urlOf(database), user, password);
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load().migrate();
  }

  private void dropDatabase(String database) {
    superuser().sql("DROP DATABASE IF EXISTS " + database + " WITH (FORCE)").update();
  }

  /** 컨텍스트가 쓰는 {@code yris_cowatch}에 superuser로, 자동 커밋으로 붙는다. */
  private JdbcClient superuser() {
    return JdbcClient.create(dataSource);
  }

  private JdbcClient client(String database, String user, String password) {
    return JdbcClient.create(new DriverManagerDataSource(urlOf(database), user, password));
  }

  /** 공유 컨테이너 접속 주소에서 DB 이름만 바꾼다. 뒤에 붙은 접속 인자는 그대로 둔다. */
  private String urlOf(String database) {
    int query = sharedUrl.indexOf('?');
    String base = query < 0 ? sharedUrl : sharedUrl.substring(0, query);
    String parameters = query < 0 ? "" : sharedUrl.substring(query);
    return base.substring(0, base.lastIndexOf('/') + 1) + database + parameters;
  }
}
