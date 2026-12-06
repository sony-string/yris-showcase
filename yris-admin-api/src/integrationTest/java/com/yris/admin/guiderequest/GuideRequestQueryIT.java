package com.yris.admin.guiderequest;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.TestcontainersConfiguration;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.ScanRequest;

/**
 * 가이드 요청 목록을 실제 core 스키마와 게시본 저장소 위에서 돌린다.
 *
 * <p>요청 표는 core-api 마이그레이션이 만든다. 형제 폴더의 core-api에 그 마이그레이션이 아직 없을 수 있어, 표가 없을 때만 같은 정의로 세운다 — 있으면
 * 소유 레포의 정의가 그대로 쓰인다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "yris.asset.base-url=https://cdn.test")
class GuideRequestQueryIT {

  private static final Instant BASE = Instant.parse("2026-10-16T02:00:00Z");

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @BeforeEach
  void prepare() {
    ensureGuideRequestTable();
    clear();
  }

  @AfterEach
  void clear() {
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
    clearGuideTable();
  }

  @Test
  @DisplayName("작품별로 회원·비회원을 따로 세고(탈퇴 회원 제외), 가이드 상태는 게시 상한 이내 공개 회차 여부로 가른다")
  void aggregatesPerAnime() {
    long user1 = insertUser();
    long user2 = insertUser();
    // 공개됨 — 상한 3 이내에 공개 회차가 있다.
    long published = insertAnime("최애의 아이", "covers/oshi.jpg");
    insertEpisode(published, 1, "opened");
    putCeiling(published, 3);
    requestByMember(published, user1, BASE);
    requestByMember(published, user2, BASE.plusSeconds(60));
    requestByVisitor(published, BASE.plusSeconds(120));
    // 탈퇴한 회원의 요청은 세지 않는다 — 시각이 가장 늦어도 최근 요청 시각에 들어가지 않는다.
    long withdrawn = insertUser();
    core()
        .sql("UPDATE users SET deleted_at = now() WHERE id = :id")
        .param("id", withdrawn)
        .update();
    requestByMember(published, withdrawn, BASE.plusSeconds(600));
    long onlyWithdrawn = insertAnime("탈퇴 회원만", null);
    requestByMember(onlyWithdrawn, withdrawn, BASE);
    // 준비 중 — 상한 안의 회차는 가려져 있고 공개 회차는 상한 밖이다.
    long hiddenInRange = insertAnime(null, null);
    insertEpisode(hiddenInRange, 1, "closed");
    insertEpisode(hiddenInRange, 2, "opened");
    putCeiling(hiddenInRange, 1);
    requestByVisitor(hiddenInRange, BASE.plusSeconds(30));

    MvcTestResult result = get("/v1/guide-requests?status=all");

    assertThat(result).hasStatusOk();
    assertThat(result).bodyJson().extractingPath("$.items.length()").isEqualTo(2);
    assertThat(result).bodyJson().extractingPath("$.items[0].animeId").isEqualTo((int) published);
    assertThat(result).bodyJson().extractingPath("$.items[0].titleKo").isEqualTo("최애의 아이");
    assertThat(result)
        .bodyJson()
        .extractingPath("$.items[0].coverAssetUrl")
        .isEqualTo("https://cdn.test/covers/oshi.jpg");
    assertThat(result).bodyJson().extractingPath("$.items[0].guideStatus").isEqualTo("published");
    assertThat(result).bodyJson().extractingPath("$.items[0].totalCount").isEqualTo(3);
    assertThat(result).bodyJson().extractingPath("$.items[0].memberCount").isEqualTo(2);
    assertThat(result).bodyJson().extractingPath("$.items[0].visitorCount").isEqualTo(1);
    assertThat(result)
        .bodyJson()
        .extractingPath("$.items[0].lastRequestedAt")
        .isEqualTo("2026-10-16T02:02:00Z");
    assertThat(result).bodyJson().extractingPath("$.items[1].titleKo").isNull();
    assertThat(result).bodyJson().extractingPath("$.items[1].coverAssetUrl").isNull();
    assertThat(result).bodyJson().extractingPath("$.items[1].guideStatus").isEqualTo("preparing");

    // 기본값은 준비 중만이다 — 공개된 작품이 빠진다.
    assertThat(get("/v1/guide-requests"))
        .bodyJson()
        .extractingPath("$.items[*].animeId")
        .asArray()
        .containsExactly((int) hiddenInRange);
  }

  @Test
  @DisplayName("요청이 없으면 빈 목록이다")
  void emptyList() {
    assertThat(get("/v1/guide-requests"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.items.length()")
        .isEqualTo(0);
  }

  @Test
  @DisplayName("어휘 밖 값은 400 invalid-query, 세션이 없으면 401이다")
  void rejectsInvalidAndUnauthenticated() {
    for (String query : new String[] {"status=published", "sort=name"}) {
      assertThat(get("/v1/guide-requests?" + query))
          .as(query)
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-query");
    }
    assertThat(mvc.get().uri("/v1/guide-requests").exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
  }

  private MvcTestResult get(String uri) {
    return mvc.get()
        .uri(uri)
        .session(
            AdminSessionTestSupport.authenticatedSession(
                AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
        .exchange();
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }

  /** core-api 마이그레이션과 같은 정의 — 표가 이미 있으면 아무것도 하지 않는다. */
  private void ensureGuideRequestTable() {
    core()
        .sql(
            """
            CREATE TABLE IF NOT EXISTS guide_request (
                id         BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
                anime_id   BIGINT NOT NULL REFERENCES anime (id) ON DELETE CASCADE,
                user_id    BIGINT REFERENCES users (id) ON DELETE CASCADE,
                visitor_id UUID,
                created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
                CONSTRAINT ck_guide_request_requester CHECK ((user_id IS NULL) <> (visitor_id IS NULL))
            )
            """)
        .update();
  }

  private long insertUser() {
    return core()
        .sql(
            "INSERT INTO users (uid, name, created_at, updated_at)"
                + " VALUES (:uid, '회원', now(), now()) RETURNING id")
        .param("uid", UUID.randomUUID())
        .query(Long.class)
        .single();
  }

  private long insertAnime(String titleKo, String coverKey) {
    long titleId =
        core()
            .sql("INSERT INTO translation (ko_text) VALUES (:koText) RETURNING id")
            .param("koText", titleKo)
            .query(Long.class)
            .single();
    long animeId =
        core()
            .sql(
                """
                INSERT INTO anime (title_translation_id, cover_asset_key, publish_status)
                VALUES (:titleId, :coverKey, 'opened') RETURNING id
                """)
            .param("titleId", titleId)
            .param("coverKey", coverKey)
            .query(Long.class)
            .single();
    core()
        .sql("INSERT INTO season (anime_id, season_number) VALUES (:animeId, 1)")
        .param("animeId", animeId)
        .update();
    return animeId;
  }

  private void insertEpisode(long animeId, int absoluteNumber, String publishStatus) {
    long seasonId =
        core()
            .sql("SELECT id FROM season WHERE anime_id = :animeId")
            .param("animeId", animeId)
            .query(Long.class)
            .single();
    long titleId =
        core()
            .sql("INSERT INTO translation (ko_text) VALUES ('회차') RETURNING id")
            .query(Long.class)
            .single();
    core()
        .sql(
            """
            INSERT INTO episode (season_id, anime_id, episode_number, absolute_number,
                                 title_translation_id, publish_status)
            VALUES (:seasonId, :animeId, :number, :number, :titleId, :publishStatus)
            """)
        .param("seasonId", seasonId)
        .param("animeId", animeId)
        .param("number", absoluteNumber)
        .param("titleId", titleId)
        .param("publishStatus", publishStatus)
        .update();
  }

  private void requestByMember(long animeId, long userId, Instant createdAt) {
    core()
        .sql(
            "INSERT INTO guide_request (anime_id, user_id, created_at)"
                + " VALUES (:animeId, :userId, :createdAt)")
        .param("animeId", animeId)
        .param("userId", userId)
        .param("createdAt", Timestamp.from(createdAt))
        .update();
  }

  private void requestByVisitor(long animeId, Instant createdAt) {
    core()
        .sql(
            "INSERT INTO guide_request (anime_id, visitor_id, created_at)"
                + " VALUES (:animeId, :visitorId, :createdAt)")
        .param("animeId", animeId)
        .param("visitorId", UUID.randomUUID())
        .param("createdAt", Timestamp.from(createdAt))
        .update();
  }

  /** 게시가 쓰는 것과 같은 작품 메타 아이템. */
  private static void putCeiling(long animeId, int ceiling) {
    try (DynamoDbClient client = TestcontainersConfiguration.dynamoDbClient()) {
      client.putItem(
          PutItemRequest.builder()
              .tableName(TestcontainersConfiguration.GUIDE_TABLE)
              .item(
                  Map.of(
                      "PK", AttributeValue.fromS(animeId + "#meta"),
                      "SK", AttributeValue.fromS("meta"),
                      "publishedCeiling", AttributeValue.fromN(Integer.toString(ceiling))))
              .build());
    }
  }

  private static void clearGuideTable() {
    try (DynamoDbClient client = TestcontainersConfiguration.dynamoDbClient()) {
      client
          .scan(ScanRequest.builder().tableName(TestcontainersConfiguration.GUIDE_TABLE).build())
          .items()
          .forEach(
              item ->
                  client.deleteItem(
                      DeleteItemRequest.builder()
                          .tableName(TestcontainersConfiguration.GUIDE_TABLE)
                          .key(Map.of("PK", item.get("PK"), "SK", item.get("SK")))
                          .build()));
    }
  }
}
