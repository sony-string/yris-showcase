package com.yris.admin.curation;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 어드민 쓰기 네 조작이 감사 표에 무엇을 남기는지 — <strong>두 논리 DB에 걸친</strong> 확인이다.
 *
 * <p>조작은 core에서 커밋되고 기록은 admin에서 별도 트랜잭션으로 남는다. 한 트랜잭션에 묶는 지점이 없으므로 «조작이 성공했으니 기록도 있겠지»가 성립하지 않고,
 * 그래서 조작 표면을 HTTP로 두드린 뒤 <strong>다른 DB의 행</strong>을 직접 읽는 것이 이 검사의 형태다.
 *
 * <p>요지({@code detail})까지 보는 것은 그것이 감사의 쓸모이기 때문이다 — 동사와 대상만 남으면 «누가 뭘 했다»는 알아도 «무엇이 어떻게 바뀌었다»를 알 수
 * 없어, 사고 조사에서 결국 원본 데이터를 다시 뒤지게 된다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "yris.asset.base-url=https://cdn.test")
class CurationAuditIT {

  private static final long ONE_PIECE_ID = 21L;

  @Autowired private MockMvcTester mvc;

  @Autowired private ObjectMapper objectMapper;

  /** 기본 DataSource 기준 정리 수단 — 감사 표가 사는 논리 DB가 어드민 자기 것이다. */
  @Autowired private DatabaseCleaner databaseCleaner;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @Autowired private DataSource adminDataSource;

  @BeforeEach
  @AfterEach
  void clearBothDatabases() {
    databaseCleaner.clear();
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  /**
   * 쓰기 네 조작이 각각 한 줄씩, 일어난 순서대로 남는다.
   *
   * <p>네 조작을 한 테스트에 잇는 것은 의도다 — 조작마다 따로 보면 «호출 한 줄을 빠뜨린 조작»이 다른 테스트의 초록에 묻힌다. 네 줄이 순서대로 서는지가 곧 배선
   * 누락이 없다는 뜻이다.
   */
  @Test
  @DisplayName("생성·저장·반영·삭제가 각각 한 줄씩 동사·대상·요지와 함께 남는다")
  void recordsOneEventPerWriteOperation() {
    CurationFixtures.insertAnime(core(), ONE_PIECE_ID, "원피스");
    long standing = CurationFixtures.insertSection(core(), "hidden-gems", "숨은 명작");

    assertThat(
            post(
                """
                {"slug": "beginner-friendly",
                 "title": {"ko": "입문용", "en": "Beginner friendly"},
                 "items": [{"animeId": 21}]}
                """))
        .hasStatusOk();
    long created = sectionIdOf("beginner-friendly");
    assertThat(
            put(
                created,
                """
                {"slug": "beginner-friendly", "title": {"ko": "새 제목"}, "items": []}
                """))
        .hasStatusOk();
    assertThat(applyPublishedSet(List.of(standing))).hasStatusOk();
    assertThat(delete(created)).hasStatusOk();

    List<AuditRow> rows = auditRows();
    assertThat(rows)
        .extracting(AuditRow::action)
        .containsExactly("section.create", "section.update", "release.apply", "section.delete");
    assertThat(rows)
        .extracting(AuditRow::actorName)
        .containsOnly(AdminSessionTestSupport.ACCOUNT_ID);

    AuditRow create = rows.get(0);
    assertThat(create.targetType()).isEqualTo("curation_section");
    assertThat(create.targetId()).isEqualTo(created);
    assertThat(create.targetLabel()).isEqualTo("입문용");
    assertThat(text(create, "slug")).isEqualTo("beginner-friendly");
    assertThat(text(create, "titleEn")).isEqualTo("Beginner friendly");

    AuditRow update = rows.get(1);
    assertThat(update.targetLabel()).as("이름 스냅샷은 조작 시점 값이다").isEqualTo("새 제목");
    assertThat(detail(update).path("changed").path("titleKo").path("from").asString())
        .isEqualTo("입문용");
    assertThat(detail(update).path("changed").path("titleKo").path("to").asString())
        .isEqualTo("새 제목");
    assertThat(detail(update).path("changed").path("titleEn").path("to").isNull())
        .as("지워진 영문 제목도 바뀐 필드다")
        .isTrue();
    assertThat(detail(update).path("items").path("removed").path(0).asLong())
        .isEqualTo(ONE_PIECE_ID);

    AuditRow apply = rows.get(2);
    assertThat(apply.targetType()).isEqualTo("curation_published");
    assertThat(apply.targetId()).as("대상이 행 하나가 아니면 식별자가 없다").isNull();
    assertThat(apply.targetLabel()).isEqualTo("게시 구성");
    assertThat(detail(apply).path("sectionCount").asInt()).isEqualTo(1);
    assertThat(detail(apply).path("sectionIds").path(0).asLong()).isEqualTo(standing);

    AuditRow deletion = rows.get(3);
    assertThat(deletion.targetLabel()).isEqualTo("새 제목");
    assertThat(text(deletion, "slug")).isEqualTo("beginner-friendly");
    assertThat(detail(deletion).path("itemCount").asInt()).isZero();
  }

  /** 조작이 성립하지 않았는데 기록만 남으면, 감사가 있지도 않은 사건을 참으로 말하게 된다. */
  @Test
  @DisplayName("검증에 걸려 끝난 저장은 감사에 아무것도 남기지 않는다")
  void writesNothingWhenValidationRejects() {
    long sectionId = CurationFixtures.insertSection(core(), "beginner-friendly", "입문용");

    assertThat(
            put(
                sectionId,
                """
            {"slug": "Beginner_Friendly", "title": {"ko": "입문용"}}
            """))
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");

    assertThat(CurationFixtures.countRows(admin(), "admin_audit_log")).isZero();
  }

  /** 감사 표의 한 줄. 요지는 JSON 문자열 그대로 받아 검사 지점에서 푼다. */
  private record AuditRow(
      String actorName,
      String action,
      String targetType,
      Long targetId,
      String targetLabel,
      String detail) {}

  private List<AuditRow> auditRows() {
    return admin()
        .sql(
            """
            SELECT actor_name, action, target_type, target_id, target_label, detail::text
              FROM admin_audit_log
             ORDER BY id
            """)
        .query(
            (rs, rowNum) ->
                new AuditRow(
                    rs.getString(1),
                    rs.getString(2),
                    rs.getString(3),
                    rs.getObject(4, Long.class),
                    rs.getString(5),
                    rs.getString(6)))
        .list();
  }

  private JsonNode detail(AuditRow row) {
    return objectMapper.readTree(row.detail());
  }

  private String text(AuditRow row, String field) {
    return detail(row).path(field).asString();
  }

  private long sectionIdOf(String slug) {
    return core()
        .sql("SELECT id FROM curation_section WHERE slug = :slug")
        .param("slug", slug)
        .query(Long.class)
        .single();
  }

  private MvcTestResult post(String body) {
    return mvc.post()
        .uri("/v1/curations")
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private MvcTestResult put(long sectionId, String body) {
    return mvc.put()
        .uri("/v1/curations/%d".formatted(sectionId))
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private MvcTestResult delete(long sectionId) {
    return mvc.delete().uri("/v1/curations/%d".formatted(sectionId)).session(session()).exchange();
  }

  private MvcTestResult applyPublishedSet(List<Long> sectionIds) {
    return mvc.put()
        .uri("/v1/curations/published-set")
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"sectionIds\": %s}".formatted(sectionIds))
        .exchange();
  }

  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }

  private JdbcClient admin() {
    return JdbcClient.create(adminDataSource);
  }
}
