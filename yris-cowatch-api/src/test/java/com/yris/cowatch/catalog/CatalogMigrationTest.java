package com.yris.cowatch.catalog;

import static com.yris.cowatch.catalog.SqlOutcome.OK;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.PostgresDataJpaTest;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 마이그레이션을 새 DB에 직접 적용해 보는 검사. 표시 이름의 {@code #n}은 {@code
 * yris-docs/story/fdh-230-같이보기-작품-회차-수집/fdh-264-작품-조회-서버/spec.md} 케이스 표 번호다.
 *
 * <p>공유 컨테이너의 {@code yris_cowatch}는 컨텍스트가 superuser로 이미 적재했으므로, 빈 DB와 운영 모양(superuser가 아닌 {@code
 * cowatch_api}가 적재하고 {@code admin_api}가 접속)은 컨테이너 안에 새 DB를 만들어 Flyway를 직접 돌려야 볼 수 있다. {@code CREATE
 * DATABASE}는 트랜잭션 안에서 돌지 않으므로 테스트 트랜잭션을 끈다.
 *
 * <p>역할은 DB가 아니라 컨테이너 전체에 하나다. 그래서 역할이 없을 때(17)와 있을 때(16)를 한 테스트에서 순서대로 돌리고, 끝에 만든 DB와 역할을 모두 지운다 —
 * 남겨 두면 뒤에 도는 테스트가 역할 유무에 따라 갈린다.
 */
@PostgresDataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@ExtendWith(OutputCaptureExtension.class)
class CatalogMigrationTest {

  private static final String COWATCH_API = "cowatch_api";
  private static final String ADMIN_API = "admin_api";
  private static final String ROLE_PASSWORD = "catalog-migration-test";
  private static final String SKIP_NOTICE = "role admin_api 가 없어 같이보기 작품 표 GRANT 를 건너뛴다";

  /** V27 OTT 링크 표 GRANT를 건너뛸 때의 NOTICE — V3 문구와 달라 V3 줄 수에 섞이지 않는다. */
  private static final String OTT_SKIP_NOTICE = "role admin_api 가 없어 OTT 링크 표 GRANT 를 건너뛴다";

  private static final List<String> TABLES =
      List.of("cowatch_title", "cowatch_netflix_title", "cowatch_episode");

  /** V27이 더한 OTT 공용 표 셋(SPEC-FDH-409-cowatch-api §3.1). */
  private static final List<String> OTT_TABLES =
      List.of("cowatch_ott_title", "cowatch_episode_link", "cowatch_title_ott_status");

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
      "#1·FDH-409 케이스 1 — 빈 DB에 전부 적용하면 표 6개·정규화 함수·옛 제약과 인덱스 이름 14개·새 이름 14개가 생기고 제목 칸에 정렬"
          + " 규칙 지정이 없다")
  void appliesToEmptyDatabase() {
    String database = "catalog_migration_empty";
    superuser().sql("CREATE DATABASE " + database).update();
    try {
      MigrateResult result = migrate(database, superuserName, superuserPassword);
      assertThat(result.success).isTrue();
      // 마지막 버전이 아니라 작품 표 V3이 적용됐는지 본다 — 뒤 번호는 다른 기능(채팅 V4~)이 쓴다.
      assertThat(result.migrations).extracting(migration -> migration.version).contains("3");

      JdbcClient db = client(database, superuserName, superuserPassword);
      assertThat(
              db.sql(
                      """
                      SELECT table_name FROM information_schema.tables
                       WHERE table_schema = 'public' AND table_name LIKE 'cowatch%'
                      """)
                  .query(String.class)
                  .list())
          .containsExactlyInAnyOrderElementsOf(
              Stream.concat(TABLES.stream(), OTT_TABLES.stream()).toList());
      assertThat(
              db.sql(
                      """
                      SELECT format('volatile=%s strict=%s parallel=%s',
                                    provolatile, proisstrict, proparallel)
                        FROM pg_proc WHERE proname = 'cowatch_search_norm'
                      """)
                  .query(String.class)
                  .list())
          .as("IMMUTABLE·STRICT·PARALLEL SAFE 한 벌")
          .containsExactly("volatile=i strict=t parallel=s");
      assertThat(namedObjects(db, TABLES))
          .as("옛 이름 14개 그대로(LD-2)")
          .containsExactlyInAnyOrderEntriesOf(
              Map.ofEntries(
                  Map.entry("cowatch_title_tmdb_id_key", "partial unique index"),
                  Map.entry("cowatch_netflix_title_title_netflix_key", "partial unique index"),
                  Map.entry("cowatch_episode_netflix_video_id_key", "partial unique index"),
                  Map.entry("cowatch_episode_episode_id_key", "partial unique index"),
                  Map.entry("cowatch_episode_season_episode_key", "deferrable unique"),
                  Map.entry("cowatch_episode_cumulative_number_key", "deferrable unique"),
                  Map.entry("cowatch_episode_link_state_check", "check"),
                  Map.entry("cowatch_episode_runtime_pair_check", "check"),
                  Map.entry("cowatch_title_deleted_unpublished_check", "check"),
                  Map.entry("cowatch_title_anime_id_idx", "partial index"),
                  Map.entry("cowatch_episode_netflix_title_ref_idx", "index"),
                  Map.entry("cowatch_episode_tmdb_key", "partial unique index"),
                  Map.entry("cowatch_episode_number_origin_check", "check"),
                  Map.entry("cowatch_title_episode_group_pair_check", "check")));
      assertThat(namedObjects(db, OTT_TABLES))
          .as("V27 새 이름 14개(PK·FK 뺌, SPEC-FDH-409-cowatch-api §3.1 표)")
          .containsExactlyInAnyOrderEntriesOf(
              Map.ofEntries(
                  Map.entry("cowatch_ott_title_provider_check", "check"),
                  Map.entry("cowatch_ott_title_version_check", "check"),
                  Map.entry("cowatch_ott_title_id_provider_key", "unique"),
                  Map.entry("cowatch_ott_title_title_external_key", "partial unique index"),
                  Map.entry("cowatch_episode_link_provider_check", "check"),
                  Map.entry("cowatch_episode_link_state_check", "check"),
                  Map.entry("cowatch_episode_link_video_format_check", "check"),
                  Map.entry("cowatch_episode_link_runtime_check", "check"),
                  Map.entry("cowatch_episode_link_opening_check", "check"),
                  Map.entry("cowatch_episode_link_recap_check", "check"),
                  Map.entry("cowatch_episode_link_video_id_key", "unique"),
                  Map.entry("cowatch_episode_link_episode_provider_key", "unique"),
                  Map.entry("cowatch_episode_link_ott_title_ref_idx", "index"),
                  Map.entry("cowatch_title_ott_status_provider_check", "check")));
      assertThat(
              db.sql(
                      """
                      SELECT table_name || '.' || column_name AS name,
                             coalesce(collation_name, '(기본)') AS collation
                        FROM information_schema.columns
                       WHERE table_name IN ('cowatch_title', 'cowatch_episode')
                         AND column_name IN ('title_ko', 'title_en')
                      """)
                  .query((rs, i) -> Map.entry(rs.getString("name"), rs.getString("collation")))
                  .list())
          .containsExactlyInAnyOrder(
              Map.entry("cowatch_title.title_ko", "(기본)"),
              Map.entry("cowatch_title.title_en", "(기본)"),
              Map.entry("cowatch_episode.title_ko", "(기본)"),
              Map.entry("cowatch_episode.title_en", "(기본)"));
    } finally {
      dropDatabase(database);
    }
  }

  @Test
  @DisplayName(
      "#17·#16·FDH-409 케이스 13·14 — admin_api가 없으면 V3·V27 NOTICE 한 줄씩으로 GRANT만 건너뛰고, 있으면 옛 세 표와 새 세 표에"
          + " 읽기·넣기·고치기를, 링크 표에만 지우기를 주고 방 표는 막는다")
  void grantsOnlyWhenAdminRoleExists(CapturedOutput output) {
    String withoutRole = "catalog_migration_without_admin";
    String withRole = "catalog_migration_with_admin";
    try {
      superuser()
          .sql("CREATE ROLE " + COWATCH_API + " LOGIN PASSWORD '" + ROLE_PASSWORD + "'")
          .update();

      // 17 — 역할 없이 적용
      bootstrap(withoutRole);
      int noticesBefore = countNotices(output);
      int ottNoticesBefore = countNotices(output, OTT_SKIP_NOTICE);
      assertThat(migrate(withoutRole, COWATCH_API, ROLE_PASSWORD).success).isTrue();
      assertThat(countNotices(output) - noticesBefore).as("건너뛴다는 V3 NOTICE").isEqualTo(1);
      assertThat(countNotices(output, OTT_SKIP_NOTICE) - ottNoticesBefore)
          .as("건너뛴다는 V27 NOTICE")
          .isEqualTo(1);

      // 16 — 운영 모양: 역할이 있는 상태에서 cowatch_api가 적용하고 admin_api로 접속
      superuser()
          .sql("CREATE ROLE " + ADMIN_API + " LOGIN PASSWORD '" + ROLE_PASSWORD + "'")
          .update();
      bootstrap(withRole);
      noticesBefore = countNotices(output);
      ottNoticesBefore = countNotices(output, OTT_SKIP_NOTICE);
      assertThat(migrate(withRole, COWATCH_API, ROLE_PASSWORD).success).isTrue();
      assertThat(countNotices(output) - noticesBefore).as("역할이 있으면 NOTICE 없음").isZero();
      assertThat(countNotices(output, OTT_SKIP_NOTICE) - ottNoticesBefore)
          .as("역할이 있으면 V27 NOTICE 없음")
          .isZero();

      JdbcTemplate admin = new JdbcTemplate(dataSourceOf(withRole, ADMIN_API, ROLE_PASSWORD));
      assertAdminCanReadInsertUpdate(admin);
      for (String table : TABLES) {
        assertThat(SqlOutcome.autocommit(admin, "DELETE FROM " + table + " WHERE id = 1"))
            .as("%s DELETE", table)
            .isEqualTo(SqlOutcome.denied());
      }
      assertAdminCanUseOttTables(admin);
      // 같은 DB의 방 표(V1·V2)는 어드민에게 열지 않는다
      for (String table : List.of("room", "room_participation", "room_host_handover")) {
        assertThat(SqlOutcome.autocommit(admin, "SELECT count(*) FROM " + table))
            .as("%s SELECT", table)
            .isEqualTo(SqlOutcome.denied());
      }
    } finally {
      dropDatabase(withoutRole);
      dropDatabase(withRole);
      superuser().sql("DROP ROLE IF EXISTS " + ADMIN_API).update();
      superuser().sql("DROP ROLE IF EXISTS " + COWATCH_API).update();
    }
  }

  @Test
  @DisplayName(
      "#29a — V3까지 적용된 표에 행이 있을 때 배너 마이그레이션을 적용하면 열이 생기고 기존 행은 NULL이며 admin_api가 그 열을 읽고 고친다")
  void addsBannerColumnToExistingRows() {
    String database = "catalog_migration_banner";
    try {
      superuser()
          .sql("CREATE ROLE " + COWATCH_API + " LOGIN PASSWORD '" + ROLE_PASSWORD + "'")
          .update();
      superuser()
          .sql("CREATE ROLE " + ADMIN_API + " LOGIN PASSWORD '" + ROLE_PASSWORD + "'")
          .update();
      bootstrap(database);
      assertThat(migrate(database, COWATCH_API, ROLE_PASSWORD, "3").success).isTrue();
      JdbcClient owner = client(database, COWATCH_API, ROLE_PASSWORD);
      long existing =
          owner
              .sql(
                  """
                  INSERT INTO cowatch_title (tmdb_id, cover_asset_key)
                  VALUES (29001, 'cowatch-cover/1/cover.aa.img') RETURNING id
                  """)
              .query(Long.class)
              .single();

      assertThat(migrate(database, COWATCH_API, ROLE_PASSWORD).success).isTrue();

      assertThat(
              owner
                  .sql(
                      """
                      SELECT data_type FROM information_schema.columns
                       WHERE table_name = 'cowatch_title' AND column_name = 'banner_asset_key'
                      """)
                  .query(String.class)
                  .list())
          .containsExactly("text");
      assertThat(
              owner
                  .sql(
                      """
                      SELECT banner_asset_key IS NULL
                             AND cover_asset_key = 'cowatch-cover/1/cover.aa.img'
                        FROM cowatch_title WHERE id = ?
                      """)
                  .param(existing)
                  .query(Boolean.class)
                  .single())
          .as("기존 행의 배너는 NULL, 목록용 키는 그대로")
          .isTrue();
      JdbcTemplate admin = new JdbcTemplate(dataSourceOf(database, ADMIN_API, ROLE_PASSWORD));
      assertThat(SqlOutcome.autocommit(admin, "SELECT banner_asset_key FROM cowatch_title"))
          .isEqualTo(OK);
      assertThat(
              SqlOutcome.autocommit(
                  admin,
                  "UPDATE cowatch_title SET banner_asset_key = 'cowatch-cover/1/banner.bb.img'"
                      + " WHERE id = ?",
                  existing))
          .isEqualTo(OK);
    } finally {
      dropDatabase(database);
      superuser().sql("DROP ROLE IF EXISTS " + ADMIN_API).update();
      superuser().sql("DROP ROLE IF EXISTS " + COWATCH_API).update();
    }
  }

  @Test
  @DisplayName(
      "#29b — V9까지 적용된 표에 TV 작품이 있을 때 종류 칸 마이그레이션을 적용하면 기존 행은 TV, 유일 인덱스는 같은 이름으로"
          + " (kind, tmdb_id)가 되고 admin_api가 그 칸을 읽고 넣고 고친다")
  void addsKindColumnAndWidensTmdbKey() {
    String database = "catalog_migration_kind";
    try {
      superuser()
          .sql("CREATE ROLE " + COWATCH_API + " LOGIN PASSWORD '" + ROLE_PASSWORD + "'")
          .update();
      superuser()
          .sql("CREATE ROLE " + ADMIN_API + " LOGIN PASSWORD '" + ROLE_PASSWORD + "'")
          .update();
      bootstrap(database);
      assertThat(migrate(database, COWATCH_API, ROLE_PASSWORD, "9").success).isTrue();
      JdbcClient owner = client(database, COWATCH_API, ROLE_PASSWORD);
      long existing =
          owner
              .sql(
                  "INSERT INTO cowatch_title (tmdb_id, title_ko) VALUES (12429, '기존 TV') RETURNING id")
              .query(Long.class)
              .single();

      MigrateResult result = migrate(database, COWATCH_API, ROLE_PASSWORD);
      assertThat(result.success).isTrue();
      assertThat(result.migrations).extracting(migration -> migration.version).contains("10");

      assertThat(
              owner
                  .sql(
                      """
                      SELECT format('%s(%s) nullable=%s default=%s', data_type,
                                    character_maximum_length, is_nullable, column_default)
                        FROM information_schema.columns
                       WHERE table_name = 'cowatch_title' AND column_name = 'kind'
                      """)
                  .query(String.class)
                  .list())
          .containsExactly("character varying(16) nullable=NO default='TV'::character varying");
      assertThat(
              owner
                  .sql("SELECT kind FROM cowatch_title WHERE id = ?")
                  .param(existing)
                  .query(String.class)
                  .single())
          .as("기존 행은 TV")
          .isEqualTo("TV");
      assertThat(
              owner
                  .sql(
                      """
                      SELECT indexdef FROM pg_indexes
                       WHERE tablename = 'cowatch_title' AND indexname = 'cowatch_title_tmdb_id_key'
                      """)
                  .query(String.class)
                  .list())
          .as("이름은 그대로, 칸만 (종류, TMDB 번호)이고 지우지 않은 행만")
          .containsExactly(
              "CREATE UNIQUE INDEX cowatch_title_tmdb_id_key ON public.cowatch_title"
                  + " USING btree (kind, tmdb_id) WHERE (deleted_at IS NULL)");

      JdbcTemplate adminTemplate =
          new JdbcTemplate(dataSourceOf(database, ADMIN_API, ROLE_PASSWORD));
      JdbcClient admin = JdbcClient.create(adminTemplate);
      assertThat(SqlOutcome.autocommit(adminTemplate, "SELECT kind FROM cowatch_title"))
          .isEqualTo(OK);
      assertThat(
              SqlOutcome.autocommit(
                  adminTemplate,
                  "INSERT INTO cowatch_title (kind, tmdb_id) VALUES ('MOVIE', 12429)"))
          .as("기존 TV 12429 옆에 영화 12429")
          .isEqualTo(OK);
      long unkinded =
          admin
              .sql("INSERT INTO cowatch_title (tmdb_id) VALUES (29002) RETURNING id")
              .query(Long.class)
              .single();
      assertThat(
              admin
                  .sql("SELECT kind FROM cowatch_title WHERE id = ?")
                  .param(unkinded)
                  .query(String.class)
                  .single())
          .as("종류를 모르는 옛 어드민의 INSERT는 TV로 들어간다")
          .isEqualTo("TV");
      assertThat(
              SqlOutcome.autocommit(
                  adminTemplate, "UPDATE cowatch_title SET kind = 'MOVIE' WHERE id = ?", unkinded))
          .isEqualTo(OK);
    } finally {
      dropDatabase(database);
      superuser().sql("DROP ROLE IF EXISTS " + ADMIN_API).update();
      superuser().sql("DROP ROLE IF EXISTS " + COWATCH_API).update();
    }
  }

  @Test
  @DisplayName(
      "#68 — V10까지 적용된 표에 회차(작품과 함께 지운 회차 포함)가 있을 때 번호 칸 마이그레이션을 적용하면 원래 번호·자동 번호가 지금"
          + " 번호로 차고 출처는 TMDB, 제약 둘·인덱스가 생기고 admin_api가 새 칸을 읽고 넣고 고친다")
  void addsEpisodeNumberingColumns() {
    String database = "catalog_migration_numbering";
    try {
      superuser()
          .sql("CREATE ROLE " + COWATCH_API + " LOGIN PASSWORD '" + ROLE_PASSWORD + "'")
          .update();
      superuser()
          .sql("CREATE ROLE " + ADMIN_API + " LOGIN PASSWORD '" + ROLE_PASSWORD + "'")
          .update();
      bootstrap(database);
      assertThat(migrate(database, COWATCH_API, ROLE_PASSWORD, "10").success).isTrue();
      JdbcClient owner = client(database, COWATCH_API, ROLE_PASSWORD);
      long live = insertTitleWithEpisodes(owner, 209867, 3);
      long deleted = insertTitleWithEpisodes(owner, 220542, 2);
      owner
          .sql("UPDATE cowatch_episode SET deleted_at = now() WHERE cowatch_title_id = ?")
          .param(deleted)
          .update();
      owner.sql("UPDATE cowatch_title SET deleted_at = now() WHERE id = ?").param(deleted).update();

      MigrateResult result = migrate(database, COWATCH_API, ROLE_PASSWORD);
      assertThat(result.success).isTrue();
      assertThat(result.migrations).extracting(migration -> migration.version).contains("11");

      assertThat(
              owner
                  .sql(
                      """
                      SELECT format('%s.%s %s(%s) nullable=%s default=%s', table_name, column_name,
                                    data_type, character_maximum_length, is_nullable,
                                    coalesce(column_default, '-'))
                        FROM information_schema.columns
                       WHERE (table_name = 'cowatch_title'
                              AND column_name IN ('tmdb_episode_group_id', 'tmdb_episode_group_name'))
                          OR (table_name = 'cowatch_episode'
                              AND column_name IN ('tmdb_season_number', 'tmdb_episode_number',
                                                  'auto_season_number', 'auto_episode_number',
                                                  'number_source'))
                      """)
                  .query(String.class)
                  .list())
          .containsExactlyInAnyOrder(
              "cowatch_title.tmdb_episode_group_id character varying(24) nullable=YES default=-",
              "cowatch_title.tmdb_episode_group_name text() nullable=YES default=-",
              "cowatch_episode.tmdb_season_number integer() nullable=YES default=-",
              "cowatch_episode.tmdb_episode_number integer() nullable=YES default=-",
              "cowatch_episode.auto_season_number integer() nullable=YES default=-",
              "cowatch_episode.auto_episode_number integer() nullable=YES default=-",
              "cowatch_episode.number_source character varying(16) nullable=NO"
                  + " default='TMDB'::character varying");
      assertThat(
              owner
                  .sql(
                      """
                      SELECT format('%s %s:%s tmdb %s:%s auto %s:%s %s', cowatch_title_id,
                                    season_number, episode_number,
                                    tmdb_season_number, tmdb_episode_number,
                                    auto_season_number, auto_episode_number, number_source)
                        FROM cowatch_episode ORDER BY cowatch_title_id, episode_number
                      """)
                  .query(String.class)
                  .list())
          .as("지운 행까지 지금 번호가 원래 번호·자동 번호로, 출처는 TMDB")
          .containsExactly(
              live + " 1:1 tmdb 1:1 auto 1:1 TMDB",
              live + " 1:2 tmdb 1:2 auto 1:2 TMDB",
              live + " 1:3 tmdb 1:3 auto 1:3 TMDB",
              deleted + " 1:1 tmdb 1:1 auto 1:1 TMDB",
              deleted + " 1:2 tmdb 1:2 auto 1:2 TMDB");
      assertThat(
              owner
                  .sql(
                      """
                      SELECT count(*) FROM cowatch_title
                       WHERE tmdb_episode_group_id IS NULL AND tmdb_episode_group_name IS NULL
                      """)
                  .query(Integer.class)
                  .single())
          .as("기존 작품은 그룹 없음")
          .isEqualTo(2);
      assertThat(
              owner
                  .sql(
                      """
                      SELECT conname FROM pg_constraint
                       WHERE contype = 'c'
                         AND conname IN ('cowatch_episode_number_origin_check',
                                         'cowatch_title_episode_group_pair_check')
                      """)
                  .query(String.class)
                  .list())
          .containsExactlyInAnyOrder(
              "cowatch_episode_number_origin_check", "cowatch_title_episode_group_pair_check");
      assertThat(
              owner
                  .sql(
                      """
                      SELECT indexdef FROM pg_indexes
                       WHERE tablename = 'cowatch_episode' AND indexname = 'cowatch_episode_tmdb_key'
                      """)
                  .query(String.class)
                  .list())
          .as("지우지 않은 TMDB 회차만")
          .containsExactly(
              "CREATE UNIQUE INDEX cowatch_episode_tmdb_key ON public.cowatch_episode USING btree"
                  + " (cowatch_title_id, tmdb_season_number, tmdb_episode_number)"
                  + " WHERE ((deleted_at IS NULL) AND (tmdb_season_number IS NOT NULL))");

      JdbcTemplate admin = new JdbcTemplate(dataSourceOf(database, ADMIN_API, ROLE_PASSWORD));
      assertThat(
              SqlOutcome.autocommit(
                  admin,
                  """
                  SELECT tmdb_season_number, tmdb_episode_number, auto_season_number,
                         auto_episode_number, number_source FROM cowatch_episode
                  """))
          .isEqualTo(OK);
      assertThat(
              SqlOutcome.autocommit(
                  admin,
                  """
                  INSERT INTO cowatch_episode
                      (cowatch_title_id, season_number, episode_number, cumulative_number)
                  VALUES (?, 1, 4, 4)
                  """,
                  live))
          .as("원래 번호 없이 넣는 옛 어드민 INSERT는 CHECK에 걸린다")
          .isEqualTo(SqlOutcome.violation("23514", "cowatch_episode_number_origin_check"));
      assertThat(
              SqlOutcome.autocommit(
                  admin,
                  """
                  INSERT INTO cowatch_episode
                      (cowatch_title_id, season_number, episode_number, cumulative_number,
                       number_source, runtime_sec, runtime_source)
                  VALUES (?, 2, 1, 4, 'MANUAL', 1500, 'MANUAL')
                  """,
                  live))
          .as("직접 추가한 회차")
          .isEqualTo(OK);
      assertThat(
              SqlOutcome.autocommit(
                  admin,
                  """
                  UPDATE cowatch_episode
                     SET season_number = 2, episode_number = 2, number_source = 'MANUAL'
                   WHERE cowatch_title_id = ? AND tmdb_episode_number = 3
                  """,
                  live))
          .isEqualTo(OK);
      assertThat(
              SqlOutcome.autocommit(
                  admin,
                  """
                  UPDATE cowatch_title
                     SET tmdb_episode_group_id = '679231eba8ce3489ceb57efc',
                         tmdb_episode_group_name = 'Seasons'
                   WHERE id = ?
                  """,
                  live))
          .isEqualTo(OK);
    } finally {
      dropDatabase(database);
      superuser().sql("DROP ROLE IF EXISTS " + ADMIN_API).update();
      superuser().sql("DROP ROLE IF EXISTS " + COWATCH_API).update();
    }
  }

  @Test
  @DisplayName(
      "#80 — V12까지 적용된 표에 작품 둘(하나는 지운 작품)이 있을 때 정기 갱신 칸 마이그레이션을 적용하면 칸은 boolean NOT NULL"
          + " DEFAULT false, 기존 두 행은 거짓이고 admin_api가 그 칸을 읽고 고치며 칸 없이 넣은 행은 거짓이다")
  void addsAutoRefreshColumn() {
    String database = "catalog_migration_auto_refresh";
    try {
      superuser()
          .sql("CREATE ROLE " + COWATCH_API + " LOGIN PASSWORD '" + ROLE_PASSWORD + "'")
          .update();
      superuser()
          .sql("CREATE ROLE " + ADMIN_API + " LOGIN PASSWORD '" + ROLE_PASSWORD + "'")
          .update();
      bootstrap(database);
      assertThat(migrate(database, COWATCH_API, ROLE_PASSWORD, "12").success).isTrue();
      JdbcClient owner = client(database, COWATCH_API, ROLE_PASSWORD);
      long live =
          owner
              .sql("INSERT INTO cowatch_title (tmdb_id) VALUES (209867) RETURNING id")
              .query(Long.class)
              .single();
      long deleted =
          owner
              .sql(
                  "INSERT INTO cowatch_title (tmdb_id, deleted_at) VALUES (220542, now()) RETURNING id")
              .query(Long.class)
              .single();

      MigrateResult result = migrate(database, COWATCH_API, ROLE_PASSWORD);
      assertThat(result.success).isTrue();
      assertThat(result.migrations).extracting(migration -> migration.version).contains("13");

      assertThat(
              owner
                  .sql(
                      """
                      SELECT format('%s nullable=%s default=%s', data_type, is_nullable,
                                    column_default)
                        FROM information_schema.columns
                       WHERE table_name = 'cowatch_title' AND column_name = 'auto_refresh'
                      """)
                  .query(String.class)
                  .list())
          .containsExactly("boolean nullable=NO default=false");
      assertThat(
              owner
                  .sql("SELECT id, auto_refresh FROM cowatch_title ORDER BY id")
                  .query((rs, i) -> Map.entry(rs.getLong("id"), rs.getBoolean("auto_refresh")))
                  .list())
          .as("지운 작품까지 기존 행은 거짓")
          .containsExactly(Map.entry(live, false), Map.entry(deleted, false));

      JdbcTemplate adminTemplate =
          new JdbcTemplate(dataSourceOf(database, ADMIN_API, ROLE_PASSWORD));
      JdbcClient admin = JdbcClient.create(adminTemplate);
      assertThat(SqlOutcome.autocommit(adminTemplate, "SELECT auto_refresh FROM cowatch_title"))
          .isEqualTo(OK);
      assertThat(
              SqlOutcome.autocommit(
                  adminTemplate, "UPDATE cowatch_title SET auto_refresh = true WHERE id = ?", live))
          .isEqualTo(OK);
      long unflagged =
          admin
              .sql("INSERT INTO cowatch_title (tmdb_id) VALUES (29002) RETURNING id")
              .query(Long.class)
              .single();
      assertThat(
              admin
                  .sql("SELECT auto_refresh FROM cowatch_title WHERE id = ?")
                  .param(unflagged)
                  .query(Boolean.class)
                  .single())
          .as("칸을 모르는 옛 어드민의 INSERT는 거짓으로 들어간다")
          .isFalse();
    } finally {
      dropDatabase(database);
      superuser().sql("DROP ROLE IF EXISTS " + ADMIN_API).update();
      superuser().sql("DROP ROLE IF EXISTS " + COWATCH_API).update();
    }
  }

  /**
   * V10 모양(번호 칸 없음)의 TV 작품 하나와 1시즌 1화부터 {@code episodes}화까지 넣는다.
   *
   * @return 작품 ID
   */
  private static long insertTitleWithEpisodes(JdbcClient owner, long tmdbId, int episodes) {
    long title =
        owner
            .sql("INSERT INTO cowatch_title (tmdb_id) VALUES (?) RETURNING id")
            .param(tmdbId)
            .query(Long.class)
            .single();
    for (int number = 1; number <= episodes; number++) {
      owner
          .sql(
              """
              INSERT INTO cowatch_episode
                  (cowatch_title_id, season_number, episode_number, cumulative_number)
              VALUES (?, 1, ?, ?)
              """)
          .params(title, number, number)
          .update();
    }
    return title;
  }

  private void assertAdminCanReadInsertUpdate(JdbcTemplate adminTemplate) {
    JdbcClient admin = JdbcClient.create(adminTemplate);
    for (String table : TABLES) {
      assertThat(SqlOutcome.autocommit(adminTemplate, "SELECT count(*) FROM " + table))
          .as("%s SELECT", table)
          .isEqualTo(OK);
    }
    long title =
        admin
            .sql("INSERT INTO cowatch_title (tmdb_id) VALUES (16001) RETURNING id")
            .query(Long.class)
            .single();
    long source =
        admin
            .sql(
                """
                INSERT INTO cowatch_netflix_title
                    (cowatch_title_id, netflix_title_id, found_by, attach_order)
                VALUES (?, 80016001, 'MANUAL', 1) RETURNING id
                """)
            .param(title)
            .query(Long.class)
            .single();
    long episode =
        admin
            .sql(
                """
                INSERT INTO cowatch_episode
                    (cowatch_title_id, season_number, episode_number, cumulative_number,
                     tmdb_season_number, tmdb_episode_number, auto_season_number,
                     auto_episode_number)
                VALUES (?, 1, 1, 1, 1, 1, 1, 1) RETURNING id
                """)
            .param(title)
            .query(Long.class)
            .single();

    assertThat(
            SqlOutcome.autocommit(
                adminTemplate, "UPDATE cowatch_title SET published = true WHERE id = ?", title))
        .isEqualTo(OK);
    assertThat(
            SqlOutcome.autocommit(
                adminTemplate,
                "UPDATE cowatch_netflix_title SET title_mismatch = true WHERE id = ?",
                source))
        .isEqualTo(OK);
    assertThat(
            SqlOutcome.autocommit(
                adminTemplate,
                "UPDATE cowatch_episode SET runtime_sec = NULL WHERE id = ?",
                episode))
        .isEqualTo(OK);
    assertThat(
            admin
                .sql("SELECT id FROM cowatch_title WHERE id = ? FOR UPDATE")
                .param(title)
                .query(Long.class)
                .list())
        .containsExactly(title);
    assertThat(admin.sql("SELECT cowatch_search_norm('장송의 프리렌 ★')").query(String.class).single())
        .isEqualTo("장송의프리렌");
  }

  /**
   * 새 표 셋(V27) 권한 — 읽기·넣기·고치기는 셋 다, 지우기는 링크 표만(SPEC-FDH-409-cowatch-api §3.1, 케이스 13). {@link
   * #assertAdminCanReadInsertUpdate}가 넣은 작품·회차 행에 이어 붙인다.
   */
  private static void assertAdminCanUseOttTables(JdbcTemplate adminTemplate) {
    JdbcClient admin = JdbcClient.create(adminTemplate);
    for (String table : OTT_TABLES) {
      assertThat(SqlOutcome.autocommit(adminTemplate, "SELECT count(*) FROM " + table))
          .as("%s SELECT", table)
          .isEqualTo(OK);
    }
    long title = admin.sql("SELECT max(id) FROM cowatch_title").query(Long.class).single();
    long episode = admin.sql("SELECT max(id) FROM cowatch_episode").query(Long.class).single();
    long source =
        admin
            .sql(
                """
                INSERT INTO cowatch_ott_title
                    (cowatch_title_id, provider, external_id, found_by, attach_order, version,
                     bundle_code)
                VALUES (?, 'TVING', 'P001336142', 'MANUAL', 2, 'SUB', 'T100003269') RETURNING id
                """)
            .param(title)
            .query(Long.class)
            .single();
    long link =
        admin
            .sql(
                """
                INSERT INTO cowatch_episode_link
                    (cowatch_episode_id, provider, video_id, ott_title_ref, link_source,
                     runtime_sec)
                VALUES (?, 'TVING', 'E003278306', ?, 'AUTO', 1446) RETURNING id
                """)
            .params(episode, source)
            .query(Long.class)
            .single();
    assertThat(
            SqlOutcome.autocommit(
                adminTemplate,
                """
                INSERT INTO cowatch_title_ott_status
                    (cowatch_title_id, provider, last_collected_at)
                VALUES (?, 'TVING', now())
                """,
                title))
        .isEqualTo(OK);
    assertThat(
            SqlOutcome.autocommit(
                adminTemplate,
                "UPDATE cowatch_ott_title SET title_mismatch = true WHERE id = ?",
                source))
        .isEqualTo(OK);
    assertThat(
            SqlOutcome.autocommit(
                adminTemplate,
                "UPDATE cowatch_episode_link SET opening_start_sec = 0, opening_end_sec = 11"
                    + " WHERE id = ?",
                link))
        .isEqualTo(OK);
    assertThat(
            SqlOutcome.autocommit(
                adminTemplate,
                "UPDATE cowatch_title_ott_status SET last_error_stage = 'TVING'"
                    + " WHERE cowatch_title_id = ?",
                title))
        .isEqualTo(OK);
    assertThat(
            SqlOutcome.autocommit(
                adminTemplate, "DELETE FROM cowatch_episode_link WHERE id = ?", link))
        .as("링크 표 DELETE(떼기 = 행 지움)")
        .isEqualTo(OK);
    assertThat(
            SqlOutcome.autocommit(
                adminTemplate, "DELETE FROM cowatch_ott_title WHERE id = ?", source))
        .as("cowatch_ott_title DELETE")
        .isEqualTo(SqlOutcome.denied());
    assertThat(
            SqlOutcome.autocommit(
                adminTemplate,
                "DELETE FROM cowatch_title_ott_status WHERE cowatch_title_id = ?",
                title))
        .as("cowatch_title_ott_status DELETE")
        .isEqualTo(SqlOutcome.denied());
  }

  /**
   * 이름 → 종류. 기본 키·외래 키와 NOT NULL은 빼고, 유일 제약이 만든 인덱스는 제약 쪽으로 한 번만 센다.
   *
   * <p>표 묶음마다 따로 센다 — V3 회차 표와 V27 링크 표가 CHECK 이름 {@code cowatch_episode_link_state_check}를 같이
   * 쓴다(CHECK 이름은 표마다 유일).
   *
   * @return {@code partial unique index}·{@code deferrable unique}·{@code unique}·{@code
   *     check}·{@code partial index}·{@code index} 중 하나로 분류한 표
   */
  private static Map<String, String> namedObjects(JdbcClient db, List<String> tables) {
    return db
        .sql(
            """
            SELECT conname AS name,
                   CASE WHEN contype = 'c' THEN 'check'
                        WHEN condeferrable AND NOT condeferred THEN 'deferrable unique'
                        ELSE 'unique' END AS kind
              FROM pg_constraint
             WHERE contype IN ('c', 'u')
               AND conrelid::regclass::text IN (:tables)
            UNION ALL
            SELECT i.relname,
                   CASE WHEN x.indpred IS NOT NULL THEN 'partial ' ELSE '' END
                   || CASE WHEN x.indisunique THEN 'unique index' ELSE 'index' END
              FROM pg_index x
              JOIN pg_class i ON i.oid = x.indexrelid
             WHERE NOT x.indisprimary
               AND x.indrelid::regclass::text IN (:tables)
               AND NOT EXISTS (SELECT FROM pg_constraint c WHERE c.conindid = x.indexrelid)
            """)
        .param("tables", tables)
        .query((rs, i) -> Map.entry(rs.getString("name"), rs.getString("kind")))
        .list()
        .stream()
        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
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

  private MigrateResult migrate(String database, String user, String password) {
    return Flyway.configure().dataSource(urlOf(database), user, password).load().migrate();
  }

  /** 정한 버전까지만 적용한다 — 앞 버전 표에 행을 넣어 두고 다음 버전을 적용해 보려고. */
  private MigrateResult migrate(String database, String user, String password, String target) {
    return Flyway.configure()
        .dataSource(urlOf(database), user, password)
        .target(target)
        .load()
        .migrate();
  }

  private void dropDatabase(String database) {
    superuser().sql("DROP DATABASE IF EXISTS " + database + " WITH (FORCE)").update();
  }

  private static int countNotices(CapturedOutput output) {
    return countNotices(output, SKIP_NOTICE);
  }

  private static int countNotices(CapturedOutput output, String notice) {
    return output.getOut().split(notice, -1).length - 1;
  }

  /** 컨텍스트가 쓰는 {@code yris_cowatch}에 superuser로, 자동 커밋으로 붙는다. */
  private JdbcClient superuser() {
    return JdbcClient.create(dataSource);
  }

  private JdbcClient client(String database, String user, String password) {
    return JdbcClient.create(dataSourceOf(database, user, password));
  }

  private DataSource dataSourceOf(String database, String user, String password) {
    return new DriverManagerDataSource(urlOf(database), user, password);
  }

  /** 공유 컨테이너 접속 주소에서 DB 이름만 바꾼다. 뒤에 붙은 접속 인자는 그대로 둔다. */
  private String urlOf(String database) {
    int query = sharedUrl.indexOf('?');
    String base = query < 0 ? sharedUrl : sharedUrl.substring(0, query);
    String parameters = query < 0 ? "" : sharedUrl.substring(query);
    return base.substring(0, base.lastIndexOf('/') + 1) + database + parameters;
  }
}
