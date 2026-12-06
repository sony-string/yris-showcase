package com.yris.admin.policy;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.audit.service.AuditLogWriter;
import com.yris.admin.crossdb.core.repository.PolicyRepository;
import com.yris.admin.policy.repository.PolicyDraftRepository;
import com.yris.admin.policy.service.PolicyDraftWriter;
import com.yris.admin.testsupport.AdminAccountFixtures;
import com.yris.admin.testsupport.MutableClock;
import com.yris.admin.testsupport.PostgresWebSpringBootTest;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.search.Search;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.Mockito;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 정책 버전 관리 통합 테스트의 공용 바탕(SPEC-FDH-289-admin-be §4) — 모든 policy IT 가 <strong>같은 컨텍스트 하나</strong>를 쓰게
 * 대체 빈 구성을 여기 한 곳에 둔다.
 *
 * <p>진짜 포트로 부른다({@code @PostgresWebSpringBootTest}). 로그인한 세션 쿠키로 경로 6개를 치므로 인증 인터셉터·{@code
 * AuthenticatedAdmin} 리졸버·오류 디스패치까지 운영과 같은 길을 탄다 — 닫기 실패의 500(케이스 29)도 컨테이너가 낸 그대로 본다.
 *
 * <p>스파이 넷은 평소에 실물 그대로 돈다. 닫기 실패(29)·기록 실패(32)·동시 요청의 순서(11·12·27)만 그 자리를 갈아 끼운다. 시계는 앞으로 돌릴 수 있는
 * 가짜다 — 시행 시각과 저장 시각을 고정한다.
 */
@PostgresWebSpringBootTest
abstract class PolicyIntegrationTest {

  static final Instant NOW = Instant.parse("2026-10-20T01:00:00Z");

  static final String KYP = AdminAccountFixtures.KYP.id();
  static final String LEE = AdminAccountFixtures.LEE.id();

  static final String PRIVACY = "privacy-policy";
  static final String TERMS = "terms";

  private static final MutableClock TEST_CLOCK = new MutableClock(NOW);

  @TestBean Clock clock;

  @MockitoSpyBean AuditLogWriter auditLogWriter;
  @MockitoSpyBean PolicyDraftWriter policyDraftWriter;
  @MockitoSpyBean PolicyRepository policyRepository;
  @MockitoSpyBean PolicyDraftRepository policyDraftRepository;

  @LocalServerPort int port;

  @Autowired ObjectMapper objectMapper;
  @Autowired MeterRegistry meterRegistry;
  @Autowired DatabaseCleaner adminCleaner;
  @Autowired DataSource adminDataSource;

  @Autowired
  @Qualifier("coreDataSource")
  DataSource coreDataSource;

  JdbcClient coreDb;
  JdbcClient adminDb;

  private final HttpClient http = HttpClient.newHttpClient();
  private final Map<String, String> sessions = new HashMap<>();

  static Clock clock() {
    return TEST_CLOCK;
  }

  MutableClock testClock() {
    return TEST_CLOCK;
  }

  @BeforeEach
  void prepare() throws Exception {
    TEST_CLOCK.setInstant(NOW);
    coreDb = JdbcClient.create(coreDataSource);
    adminDb = JdbcClient.create(adminDataSource);
    clearDatabases();
    AdminAccountFixtures.insertAll(adminDataSource);
    sessions.put(KYP, login(AdminAccountFixtures.KYP));
    sessions.put(LEE, login(AdminAccountFixtures.LEE));
  }

  @AfterEach
  void clearAfter() {
    clearDatabases();
  }

  private void clearDatabases() {
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
    adminCleaner.clear();
  }

  // ─────────────────────────── HTTP ───────────────────────────

  /** 응답 한 건 — 본문이 JSON 이 아니거나 비면 {@code json}이 null 이다. */
  record Reply(int status, String raw, JsonNode json) {

    String type() {
      return json == null ? null : json.path("type").asString();
    }
  }

  Reply get(String path) {
    return send("GET", path, null, KYP);
  }

  Reply post(String path) {
    return send("POST", path, null, KYP);
  }

  Reply put(String path, String bodyKo, String bodyEn) {
    return put(path, bodyKo, bodyEn, KYP);
  }

  Reply put(String path, String bodyKo, String bodyEn, String actor) {
    Map<String, Object> body = new HashMap<>();
    body.put("bodyKo", bodyKo);
    body.put("bodyEn", bodyEn);
    return send("PUT", path, objectMapper.writeValueAsString(body), actor);
  }

  Reply delete(String path) {
    return send("DELETE", path, null, KYP);
  }

  /**
   * 요청 하나. {@code actor}가 null 이면 세션 쿠키 없이 보낸다.
   *
   * @param body PUT 본문 JSON — 없으면 null
   */
  Reply send(String method, String path, String body, String actor) {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .method(
                method,
                body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body));
    if (actor != null) {
      request.header("Cookie", sessions.get(actor));
    }
    try {
      HttpResponse<String> response =
          http.send(request.build(), HttpResponse.BodyHandlers.ofString());
      String raw = response.body();
      JsonNode json = raw == null || raw.isBlank() ? null : objectMapper.readTree(raw);
      return new Reply(response.statusCode(), raw, json);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(exception);
    } catch (IOException exception) {
      throw new UncheckedIOException(exception);
    }
  }

  private String login(AdminAccountFixtures.Account account) throws Exception {
    HttpResponse<String> response =
        http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/auth/login"))
                .header("Content-Type", "application/json")
                .POST(
                    HttpRequest.BodyPublishers.ofString(
                        "{\"id\":\"%s\",\"password\":\"%s\"}"
                            .formatted(account.id(), account.password())))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(response.statusCode()).isEqualTo(200);
    return response.headers().allValues("Set-Cookie").stream()
        .filter(cookie -> cookie.startsWith("ADMIN_SESSION="))
        .map(cookie -> cookie.split(";", 2)[0])
        .findFirst()
        .orElseThrow();
  }

  static String versionsPath(String slug) {
    return "/v1/policies/" + slug + "/versions";
  }

  static String versionPath(String slug, int version) {
    return versionsPath(slug) + "/" + version;
  }

  static String publishPath(String slug, int version) {
    return versionPath(slug, version) + "/publish";
  }

  // ─────────────────────────── core 픽스처 (SQL) ───────────────────────────

  /** core 정책 행 — 마이그레이션 시드가 없어 테스트가 직접 넣는다(SPEC §4). */
  long insertPolicy(String slug) {
    return coreDb
        .sql("INSERT INTO policy (slug, created_at) VALUES (:slug, :at) RETURNING id")
        .param("slug", slug)
        .param("at", Timestamp.from(NOW))
        .query(Long.class)
        .single();
  }

  /** core 에 시행된 버전과 한·영 본문을 SQL 로 넣는다 — 「SQL 로 넣은 버전」이라 작성본도 기록도 없다. */
  void insertVersion(long policyId, int version, Instant publishedAt, String ko, String en) {
    long versionId =
        coreDb
            .sql(
                "INSERT INTO policy_version (policy_id, version, published_at)"
                    + " VALUES (:policyId, :version, :at) RETURNING id")
            .param("policyId", policyId)
            .param("version", version)
            .param("at", Timestamp.from(publishedAt))
            .query(Long.class)
            .single();
    for (Map.Entry<String, String> body : Map.of("KO", ko, "EN", en).entrySet()) {
      coreDb
          .sql(
              "INSERT INTO policy_document (policy_version_id, lang, value, updated_at)"
                  + " VALUES (:versionId, :lang, :value, :at)")
          .param("versionId", versionId)
          .param("lang", body.getKey())
          .param("value", body.getValue())
          .param("at", Timestamp.from(publishedAt))
          .update();
    }
  }

  long policyId(String slug) {
    return coreDb
        .sql("SELECT id FROM policy WHERE slug = :slug")
        .param("slug", slug)
        .query(Long.class)
        .single();
  }

  long coreCount(String table) {
    return coreDb.sql("SELECT count(*) FROM " + table).query(Long.class).single();
  }

  long coreVersionCount(String slug) {
    return coreDb
        .sql(
            "SELECT count(*) FROM policy_version v JOIN policy p ON p.id = v.policy_id"
                + " WHERE p.slug = :slug")
        .param("slug", slug)
        .query(Long.class)
        .single();
  }

  /** core 본문 — 언어 코드 → 본문. 버전이 없으면 빈 맵. */
  Map<String, String> coreBodies(String slug, int version) {
    Map<String, String> bodies = new HashMap<>();
    coreDb
        .sql(
            """
            SELECT d.lang, d.value FROM policy_document d
              JOIN policy_version v ON v.id = d.policy_version_id
              JOIN policy p ON p.id = v.policy_id
             WHERE p.slug = :slug AND v.version = :version
            """)
        .param("slug", slug)
        .param("version", version)
        .query((rs, row) -> Map.entry(rs.getString(1), rs.getString(2)))
        .list()
        .forEach(entry -> bodies.put(entry.getKey(), entry.getValue()));
    return bodies;
  }

  // ─────────────────────────── admin 조회 ───────────────────────────

  /** 작성본 행 전부, id 순. */
  List<Map<String, Object>> draftRows() {
    return adminDb.sql("SELECT * FROM policy_draft ORDER BY id").query().listOfRows();
  }

  Map<String, Object> onlyDraftRow() {
    List<Map<String, Object>> rows = draftRows();
    assertThat(rows).hasSize(1);
    return rows.getFirst();
  }

  /** 그 동사의 기록 줄 수 — {@code policy_draft} 대상만. */
  long auditCount(String action) {
    return adminDb
        .sql(
            "SELECT count(*) FROM admin_audit_log"
                + " WHERE target_type = 'policy_draft' AND action = :action")
        .param("action", action)
        .query(Long.class)
        .single();
  }

  /** {@code policy_draft} 대상 기록 줄 전부, id 순. */
  List<Map<String, Object>> auditRows() {
    return adminDb
        .sql("SELECT * FROM admin_audit_log WHERE target_type = 'policy_draft' ORDER BY id")
        .query()
        .listOfRows();
  }

  double counter(String name, String tagKey, String tagValue) {
    return Search.in(meterRegistry).name(name).tag(tagKey, tagValue).counters().stream()
        .mapToDouble(counter -> counter.count())
        .sum();
  }

  // ─────────────────────────── 응답 읽기 ───────────────────────────

  /** 목록 응답에서 그 정책의 versions 배열. */
  static JsonNode versionsOf(Reply list, String slug) {
    for (JsonNode policy : list.json().path("policies")) {
      if (slug.equals(policy.path("slug").asString())) {
        return policy.path("versions");
      }
    }
    throw new AssertionError("no policy " + slug + " in " + list.raw());
  }

  /** {@code history[].action} 목록. */
  static List<String> historyActions(Reply version) {
    List<String> actions = new ArrayList<>();
    for (JsonNode item : version.json().path("history")) {
      actions.add(item.path("action").asString());
    }
    return actions;
  }

  // ─────────────────────────── 시나리오 단축 ───────────────────────────

  /** 처리방침 v1 을 SQL 로 시행해 두고 그 정책 id 를 준다. */
  long privacyV1() {
    long id = insertPolicy(PRIVACY);
    insertVersion(id, 1, NOW.minusSeconds(86_400), "제1조 v1", "Article 1 v1");
    return id;
  }

  /** 처리방침 v1(SQL) 위에 작성 중 v2 를 만들고 한·영을 저장한다. */
  void privacyDraftV2(String ko, String en) {
    privacyV1();
    assertThat(post(versionsPath(PRIVACY)).status()).isEqualTo(200);
    assertThat(put(versionPath(PRIVACY, 2), ko, en).status()).isEqualTo(200);
  }

  /** JDBC 가 돌려준 시각 칸을 {@link Instant}로. */
  static Instant instantOf(Object value) {
    if (value instanceof OffsetDateTime offset) {
      return offset.toInstant();
    }
    if (value instanceof Timestamp timestamp) {
      return timestamp.toInstant();
    }
    throw new AssertionError("not a timestamp: " + value);
  }

  /** 스파이의 실물 호출 — 저장소는 인터페이스 프록시라 스파이가 위임 응답으로 서 있고 {@code callRealMethod()}를 쓸 수 없다. */
  static Answer<?> realAnswer(Object spy) {
    return Mockito.mockingDetails(spy).getMockCreationSettings().getDefaultAnswer();
  }
}
