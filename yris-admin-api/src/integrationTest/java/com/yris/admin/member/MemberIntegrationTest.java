package com.yris.admin.member;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.audit.repository.AdminAuditLogRepository;
import com.yris.admin.crossdb.core.repository.MemberRepository;
import com.yris.admin.crossdb.core.repository.UserProfileRepository;
import com.yris.admin.member.service.NicknameRules;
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
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 회원 관리 통합 테스트의 공용 바탕(SPEC-FDH-294-admin-be §4) — 모든 member IT 가 <strong>같은 컨텍스트 하나</strong>를 쓰게 대체
 * 빈 구성을 여기 한 곳에 둔다({@code PolicyIntegrationTest} 선례).
 *
 * <p>진짜 포트로 부른다({@code @PostgresWebSpringBootTest}). 로그인한 세션 쿠키로 경로 셋을 치므로 인증 인터셉터·{@code
 * AuthenticatedAdmin} 리졸버·오류 디스패치까지 운영과 같은 길을 탄다.
 *
 * <p>스파이는 평소에 실물 그대로 돈다. 예외 주입(케이스 19·20·54·55·56)·난수 고정(44·73)·겹침 확인 경합(73)·호출 0회 확인(8·19)만 그 자리를
 * 갈아 끼우거나 센다. 시계는 고정이다 — {@code updated_at}과 파기 기준을 정한다.
 */
@PostgresWebSpringBootTest
abstract class MemberIntegrationTest {

  static final Instant NOW = Instant.parse("2026-10-20T01:00:00Z");

  static final String KYP = AdminAccountFixtures.KYP.id();
  static final String LEE = AdminAccountFixtures.LEE.id();

  /** 닉네임 판정 행의 질문별 기준값 셋 — 서로 다르게 둔다(SPEC-FDH-327-admin-api §4 행 R). */
  static final String INAPPROPRIATE_THRESHOLD = "0.650";

  static final String POLITICAL_THRESHOLD = "0.300";
  static final String IMPERSONATION_THRESHOLD = "0.800";

  /** 공통 준비의 회원 A(SPEC §4) — 닉네임·코드·성별·국가. */
  static final String A_NICKNAME = "길동01012345678";

  static final long A_CODE = 507_311L;

  private static final MutableClock TEST_CLOCK = new MutableClock(NOW);

  @TestBean Clock clock;

  @MockitoSpyBean AdminAuditLogRepository adminAuditLogRepository;
  @MockitoSpyBean MemberRepository memberRepository;
  @MockitoSpyBean UserProfileRepository userProfileRepository;
  @MockitoSpyBean NicknameRules nicknameRules;

  @MockitoSpyBean(name = "transactionManager")
  JpaTransactionManager adminTransactionManager;

  @MockitoSpyBean(name = "coreTransactionManager")
  JpaTransactionManager coreTransactionManager;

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
  private String kypSession;
  private String leeSession;

  static Clock clock() {
    return TEST_CLOCK;
  }

  @BeforeEach
  void prepare() throws Exception {
    TEST_CLOCK.setInstant(NOW);
    coreDb = JdbcClient.create(coreDataSource);
    adminDb = JdbcClient.create(adminDataSource);
    clearDatabases();
    AdminAccountFixtures.insertAll(adminDataSource);
    kypSession = login(AdminAccountFixtures.KYP);
    leeSession = login(AdminAccountFixtures.LEE);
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

  Reply search(String body) {
    return send("POST", "/v1/members/search", body, KYP);
  }

  Reply detail(String uid) {
    return send("GET", "/v1/members/" + uid, null, KYP);
  }

  Reply change(String uid, String body) {
    return send("POST", "/v1/members/" + uid + "/nickname-changes", body, KYP);
  }

  Reply change(String uid, String body, String actor) {
    return send("POST", "/v1/members/" + uid + "/nickname-changes", body, actor);
  }

  /** 닉네임 검토 목록 — {@code query}는 {@code ?} 뒤 원문(없으면 빈 문자열). */
  Reply reviews(String query) {
    return send("GET", "/v1/nickname-reviews" + (query.isEmpty() ? "" : "?" + query), null, KYP);
  }

  /** 「문제없음 확인」 — 본문은 {@code judgedNickname} 하나. */
  Reply confirm(String uid, String judgedNickname, String actor) {
    return send(
        "POST",
        "/v1/nickname-reviews/" + uid + "/confirm",
        "{\"judgedNickname\":\"%s\"}".formatted(judgedNickname),
        actor);
  }

  /** 공통 준비의 본문 B(SPEC §4) — {@code reason}만 바꿔 쓴다. */
  static String bodyB() {
    return bodyB("아리스", "전화번호 포함");
  }

  static String bodyB(String nickname, String reason) {
    return """
        {"nickname":"%s","reason":"%s","expectedNickname":"%s","expectedNicknameCode":"%s"}
        """
        .formatted(nickname, reason, A_NICKNAME, "507311");
  }

  /**
   * 요청 하나. {@code actor}가 null 이면 세션 쿠키 없이 보낸다.
   *
   * @param body POST 본문 JSON — 없으면 null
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
      request.header("Cookie", KYP.equals(actor) ? kypSession : leeSession);
    }
    try {
      HttpResponse<String> response =
          http.send(request.build(), HttpResponse.BodyHandlers.ofString());
      String raw = response.body();
      JsonNode json = null;
      if (raw != null && !raw.isBlank() && raw.strip().startsWith("{")) {
        json = objectMapper.readTree(raw);
      }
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

  // ─────────────────────────── core 픽스처 (SQL) ───────────────────────────

  /**
   * 회원 한 벌의 재료. 기본값은 활성·Google·현재 이메일 인증됨이다.
   *
   * @param id 내부 id 를 정해 넣을 때만 — 없으면 IDENTITY
   */
  record MemberSpec(
      Long id,
      UUID uid,
      String name,
      String nickname,
      long nicknameCode,
      Instant joinedAt,
      String email,
      boolean emailVerified,
      String provider,
      LocalDate birthDate,
      String gender,
      String countryCode) {

    static MemberSpec of(String nickname, long nicknameCode, Instant joinedAt) {
      return new MemberSpec(
          null,
          UUID.randomUUID(),
          "회원",
          nickname,
          nicknameCode,
          joinedAt,
          "m" + UUID.randomUUID().toString().substring(0, 8) + "@gmail.com",
          true,
          "GOOGLE",
          LocalDate.of(2000, 1, 1),
          "FEMALE",
          "KR");
    }

    MemberSpec withId(long newId) {
      return new MemberSpec(
          newId,
          uid,
          name,
          nickname,
          nicknameCode,
          joinedAt,
          email,
          emailVerified,
          provider,
          birthDate,
          gender,
          countryCode);
    }

    MemberSpec withUid(UUID newUid) {
      return new MemberSpec(
          id,
          newUid,
          name,
          nickname,
          nicknameCode,
          joinedAt,
          email,
          emailVerified,
          provider,
          birthDate,
          gender,
          countryCode);
    }

    MemberSpec withEmail(String newEmail) {
      return new MemberSpec(
          id,
          uid,
          name,
          nickname,
          nicknameCode,
          joinedAt,
          newEmail,
          emailVerified,
          provider,
          birthDate,
          gender,
          countryCode);
    }

    MemberSpec withName(String newName) {
      return new MemberSpec(
          id,
          uid,
          newName,
          nickname,
          nicknameCode,
          joinedAt,
          email,
          emailVerified,
          provider,
          birthDate,
          gender,
          countryCode);
    }
  }

  /** 넣은 회원의 식별자. */
  record Member(long userId, UUID uid, long credentialId) {

    String uidText() {
      return uid.toString();
    }
  }

  /** 공통 준비의 회원 A — {@code 길동01012345678}·507311·FEMALE·KR. */
  Member memberA() {
    return insertMember(MemberSpec.of(A_NICKNAME, A_CODE, NOW.minusSeconds(86_400 * 30)));
  }

  /** 활성 회원 한 벌 — 계정·프로필·자격 증명·현재 이메일 행. 프로필 {@code updated_at}은 하루 전이다. */
  Member insertMember(MemberSpec spec) {
    long userId =
        spec.id() == null
            ? coreDb
                .sql(
                    """
                    INSERT INTO users (uid, name, created_at, updated_at)
                    VALUES (:uid, :name, :joinedAt, :joinedAt) RETURNING id
                    """)
                .param("uid", spec.uid())
                .param("name", spec.name())
                .param("joinedAt", Timestamp.from(spec.joinedAt()))
                .query(Long.class)
                .single()
            : coreDb
                .sql(
                    """
                    INSERT INTO users (id, uid, name, created_at, updated_at)
                    VALUES (:id, :uid, :name, :joinedAt, :joinedAt) RETURNING id
                    """)
                .param("id", spec.id())
                .param("uid", spec.uid())
                .param("name", spec.name())
                .param("joinedAt", Timestamp.from(spec.joinedAt()))
                .query(Long.class)
                .single();
    coreDb
        .sql(
            """
            INSERT INTO user_profiles (user_id, birth_date, country_code, gender, nickname,
                                       nickname_code, created_at, updated_at)
            VALUES (:userId, :birthDate, :country, :gender, :nickname, :code, :joinedAt,
                    :updatedAt)
            """)
        .param("userId", userId)
        .param("birthDate", spec.birthDate())
        .param("country", spec.countryCode())
        .param("gender", spec.gender())
        .param("nickname", spec.nickname())
        .param("code", spec.nicknameCode())
        .param("joinedAt", Timestamp.from(spec.joinedAt()))
        .param("updatedAt", Timestamp.from(NOW.minusSeconds(86_400)))
        .update();
    long credentialId =
        coreDb
            .sql(
                """
                INSERT INTO credential (user_id, provider, provider_user_id)
                VALUES (:userId, :provider, :providerUserId) RETURNING id
                """)
            .param("userId", userId)
            .param("provider", spec.provider())
            .param("providerUserId", "provider-" + spec.uid())
            .query(Long.class)
            .single();
    if (spec.email() != null) {
      insertEmail(userId, credentialId, spec.email(), spec.emailVerified(), false);
    }
    return new Member(userId, spec.uid(), credentialId);
  }

  /** 바뀌기 전 이메일 행 — {@code replaced_at}이 찍혀 있다. */
  void insertReplacedEmail(Member member, String email) {
    insertEmail(member.userId(), member.credentialId(), email, true, true);
  }

  private void insertEmail(
      long userId, long credentialId, String email, boolean verified, boolean replaced) {
    coreDb
        .sql(
            """
            INSERT INTO user_email (user_id, credential_id, email, verified, verified_at,
                                    replaced_at)
            VALUES (:userId, :credentialId, :email, :verified,
                    CASE WHEN :verified THEN now() ELSE NULL END,
                    CASE WHEN :replaced THEN now() ELSE NULL END)
            """)
        .param("userId", userId)
        .param("credentialId", credentialId)
        .param("email", email)
        .param("verified", verified)
        .param("replaced", replaced)
        .update();
  }

  /** 탈퇴 표시. */
  void withdraw(Member member) {
    coreDb
        .sql("UPDATE users SET deleted_at = :at WHERE id = :id")
        .param("at", Timestamp.from(NOW.minusSeconds(3_600)))
        .param("id", member.userId())
        .update();
  }

  /** 회원 본인 저장처럼 프로필의 닉네임·코드를 바로 바꾼다. */
  void setNickname(Member member, String nickname, long code) {
    coreDb
        .sql(
            "UPDATE user_profiles SET nickname = :nickname, nickname_code = :code WHERE user_id = :id")
        .param("nickname", nickname)
        .param("code", code)
        .param("id", member.userId())
        .update();
  }

  /** 프로필 한 행의 원문 칸. */
  Map<String, Object> profileRow(Member member) {
    return coreDb
        .sql(
            """
            SELECT nickname, nickname_code, updated_at, birth_date, gender, country_code
              FROM user_profiles WHERE user_id = :id
            """)
        .param("id", member.userId())
        .query()
        .singleRow();
  }

  // ─────────────────────────── 닉네임 판정 행 (core-api 가 쓰는 표) ───────────────────────────

  /**
   * core-api 가 판정을 통과한 저장 뒤 남기는 행 한 줄 — 미확인. 점수는 문자열로 받아 {@code NUMERIC}에 그대로 넣는다.
   *
   * <p>질문별 기준값 세 칸은 서로 다른 값(SPEC §4 행 R: {@value #INAPPROPRIATE_THRESHOLD}·{@value
   * #POLITICAL_THRESHOLD}·{@value #IMPERSONATION_THRESHOLD})으로 넣는다 — 칸이 뒤바뀌면 응답·기록에서 드러난다.
   *
   * @param judgedNickname 점수가 매겨진 닉네임
   */
  void insertReview(
      Member member,
      String judgedNickname,
      String inappropriate,
      String political,
      String impersonation,
      Instant judgedAt) {
    coreDb
        .sql(
            """
            INSERT INTO nickname_ai_review (user_profile_id, nickname, inappropriate, political,
                                            impersonation, inappropriate_threshold,
                                            political_threshold, impersonation_threshold,
                                            judged_at, status)
            VALUES ((SELECT id FROM user_profiles WHERE user_id = :userId), :nickname,
                    CAST(:inappropriate AS numeric), CAST(:political AS numeric),
                    CAST(:impersonation AS numeric), CAST(:inappropriateThreshold AS numeric),
                    CAST(:politicalThreshold AS numeric), CAST(:impersonationThreshold AS numeric),
                    :judgedAt, 'UNREVIEWED')
            """)
        .param("userId", member.userId())
        .param("nickname", judgedNickname)
        .param("inappropriate", inappropriate)
        .param("political", political)
        .param("impersonation", impersonation)
        .param("inappropriateThreshold", INAPPROPRIATE_THRESHOLD)
        .param("politicalThreshold", POLITICAL_THRESHOLD)
        .param("impersonationThreshold", IMPERSONATION_THRESHOLD)
        .param("judgedAt", Timestamp.from(judgedAt))
        .update();
  }

  /** 판정 행을 확인됨으로 둔다 — 다른 어드민이 먼저 확인한 상태. */
  void markReviewed(Member member, String via, String actor, Instant reviewedAt) {
    coreDb
        .sql(
            """
            UPDATE nickname_ai_review
               SET status = 'REVIEWED', reviewed_via = :via, reviewed_by = :actor,
                   reviewed_at = :reviewedAt
             WHERE user_profile_id = (SELECT id FROM user_profiles WHERE user_id = :userId)
            """)
        .param("via", via)
        .param("actor", actor)
        .param("reviewedAt", Timestamp.from(reviewedAt))
        .param("userId", member.userId())
        .update();
  }

  /** 판정 행 원문 칸 — 없으면 null. */
  Map<String, Object> reviewRow(Member member) {
    return coreDb
        .sql(
            """
            SELECT r.* FROM nickname_ai_review r
              JOIN user_profiles p ON p.id = r.user_profile_id
             WHERE p.user_id = :userId
            """)
        .param("userId", member.userId())
        .query()
        .listOfRows()
        .stream()
        .findFirst()
        .orElse(null);
  }

  long coreCount(String table) {
    return coreDb.sql("SELECT count(*) FROM " + table).query(Long.class).single();
  }

  // ─────────────────────────── admin 기록 ───────────────────────────

  /** 기록 한 줄을 시각을 정해 넣는다 — {@code detail}은 JSON 원문(없으면 null). */
  void insertAudit(
      String actor,
      String action,
      String targetType,
      long targetId,
      String targetLabel,
      String detailJson,
      Instant createdAt) {
    adminDb
        .sql(
            """
            INSERT INTO admin_audit_log (actor_name, action, target_type, target_id, target_label,
                                         detail, created_at)
            VALUES (:actor, :action, :targetType, :targetId, :targetLabel,
                    CAST(:detail AS jsonb), :createdAt)
            """)
        .param("actor", actor)
        .param("action", action)
        .param("targetType", targetType)
        .param("targetId", targetId)
        .param("targetLabel", targetLabel)
        .param("detail", detailJson)
        .param("createdAt", Timestamp.from(createdAt))
        .update();
  }

  /** 변경 기록 {@code detail} JSON. */
  static String changeDetail(
      String fromNickname, String fromCode, String toNickname, String toCode, String reason) {
    return """
        {"nickname":{"from":"%s","to":"%s"},"nicknameCode":{"from":"%s","to":"%s"},"reason":"%s"}
        """
        .formatted(fromNickname, toNickname, fromCode, toCode, reason)
        .strip();
  }

  /** {@code users} 대상 기록 줄 전부, id 순. */
  List<Map<String, Object>> memberAuditRows() {
    return adminDb
        .sql("SELECT * FROM admin_audit_log WHERE target_type = 'users' ORDER BY id")
        .query()
        .listOfRows();
  }

  long auditCount(String action) {
    return adminDb
        .sql("SELECT count(*) FROM admin_audit_log WHERE action = :action")
        .param("action", action)
        .query(Long.class)
        .single();
  }

  long auditTotal() {
    return adminDb.sql("SELECT count(*) FROM admin_audit_log").query(Long.class).single();
  }

  JsonNode json(Object jsonb) {
    return objectMapper.readTree(jsonb.toString());
  }

  double counter(String name, String tagKey, String tagValue) {
    return Search.in(meterRegistry).name(name).tag(tagKey, tagValue).counters().stream()
        .mapToDouble(counter -> counter.count())
        .sum();
  }

  /** 응답 객체의 키 이름들. */
  static List<String> keysOf(JsonNode node) {
    List<String> keys = new ArrayList<>();
    node.propertyNames().forEach(keys::add);
    return keys;
  }

  /** «바뀜 없음» — 닉네임·코드·{@code updated_at} 그대로, 변경 행 0(SPEC §4 공통 준비). */
  void assertUnchanged(Member member, Map<String, Object> before) {
    Map<String, Object> after = profileRow(member);
    assertThat(after.get("nickname")).isEqualTo(before.get("nickname"));
    assertThat(after.get("nickname_code")).isEqualTo(before.get("nickname_code"));
    assertThat(after.get("updated_at").toString()).isEqualTo(before.get("updated_at").toString());
    assertThat(auditCount("users.nickname_change")).isZero();
  }

  static Instant instant(Object value) {
    if (value instanceof OffsetDateTime offset) {
      return offset.toInstant();
    }
    if (value instanceof java.sql.Timestamp timestamp) {
      return timestamp.toInstant();
    }
    throw new AssertionError("not a timestamp: " + value);
  }
}
