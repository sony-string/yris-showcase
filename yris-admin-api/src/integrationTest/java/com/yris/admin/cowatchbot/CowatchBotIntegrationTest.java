package com.yris.admin.cowatchbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.audit.repository.AdminAuditLogRepository;
import com.yris.admin.cowatchbot.service.BotSettings;
import com.yris.admin.cowatchbot.service.BotSupervisorClient;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Accepted;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.BotPage;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.BotsPage;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Outcome;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Reply;
import com.yris.admin.cowatchbot.service.CoreSystemTokenClient;
import com.yris.admin.cowatchbot.service.CowatchBotCatalogReader;
import com.yris.admin.cowatchbot.service.SystemTokenOutcome;
import com.yris.admin.cowatchbot.service.UuidV7;
import com.yris.admin.crossdb.core.repository.MemberRepository;
import com.yris.admin.crossdb.core.repository.SystemAccountRepository;
import com.yris.admin.crossdb.core.repository.UserProfileRepository;
import com.yris.admin.crossdb.cowatch.repository.CowatchTitleRepository;
import com.yris.admin.member.service.MemberReader;
import com.yris.admin.member.service.NicknameRules;
import com.yris.admin.testsupport.AdminAccountFixtures;
import com.yris.admin.testsupport.CowatchLegacyLinks;
import com.yris.admin.testsupport.MutableClock;
import com.yris.admin.testsupport.PostgresWebSpringBootTest;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 같이보기 시계 봇 통합 테스트의 공용 바탕(SPEC-FDH-307-admin-be §4) — 모든 봇 IT 가 같은 컨텍스트 하나를 쓰게 대체 빈을 여기 한 곳에 둔다.
 *
 * <p>진짜 포트로 세션 쿠키를 실어 부른다. 감독({@link BotSupervisorClient})과 core 첫 RT({@link
 * CoreSystemTokenClient})는 목이고 케이스마다 응답을 정한다 — 가짜 HTTP 감독 서버는 두지 않는다. 예외 주입 자리(회원 읽기·작품 읽기·감사 쓰기·계정
 * 행 쓰기·코드 난수·uid)는 실물을 감싼 스파이다. 시계는 고정이다.
 *
 * <p>공통 준비(SPEC-FDH-307-admin-be §4 · SPEC-FDH-336-admin-be §4): 작품 T 「진격의 거인」(3, 공개, 94화 — S1 13화
 * 49~61 · S2 12화 2153~2164 · S3 34화 2165~2198 · S4 35화 2199~2233, 모두 링크, 1,560초) · F 「장송의 프리렌」(7,
 * 공개, 70·71(링크 없음)·72) · H 「하이큐!!」(9, 비공개, 90). 시스템 계정 A 진격봇 #004213 · B 프리렌봇 #000120 · C 하이큐봇
 * #000777(만든 시각 A &lt; B &lt; C). 봇 X = 계정 A·설정 S. core 첫 RT 응답 rt1.
 */
@PostgresWebSpringBootTest
// 편성표 조회의 포스터 URL 재료 — 봇 응답에는 에셋 URL 이 없어 다른 케이스에 영향이 없다. 바탕 클래스에 두어 봇·편성 IT 가 컨텍스트 하나를 쓴다.
@TestPropertySource(properties = "yris.asset.base-url=https://cdn.test")
abstract class CowatchBotIntegrationTest {

  static final Instant NOW = Instant.parse("2026-10-21T08:00:00Z");

  /** 계정 만들기·지우기 시각(SPEC-FDH-336-admin-be §4) — 응답·행에는 마이크로초로 잘린 값이 남는다. */
  static final Instant ACCOUNT_CLOCK = Instant.parse("2026-10-24T01:10:00.123456789Z");

  static final UUID A = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5d07");
  static final UUID B = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5d08");
  static final UUID C = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5d09");

  /** 지운 시스템 계정 D(SPEC-FDH-336-admin-be §4) — {@link #insertDeletedAccountD()}로 넣는다. */
  static final UUID D = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5d0a");

  /** 회원 M 아리스(SPEC-FDH-336-admin-be §4) — {@link #insertMemberM()}으로 넣는다. */
  static final UUID M = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5e01");

  /** core 첫 RT 응답 rt1(JWT 모양 문자열). */
  static final String RT1 = "eyJhbGciOiJIUzI1NiJ9.rt1-system-account-payload.rt1-signature";

  static final UUID X = UUID.fromString("5f0c2b1e-8d3a-4c51-9e0f-1a2b3c4d5e6f");
  static final UUID Y = UUID.fromString("5f0c2b1e-8d3a-4c51-9e0f-1a2b3c4d5e70");
  static final UUID Z = UUID.fromString("5f0c2b1e-8d3a-4c51-9e0f-1a2b3c4d5e71");

  static final String KYP = AdminAccountFixtures.KYP.id();
  static final String INSTANCE = "sup-7f3a";
  static final String STARTED = "2026-10-21T07:00:00.000Z";

  static final long T = 3;
  static final long F = 7;
  static final long H = 9;
  static final long T_S1E1 = 49;
  static final long T_S1E7 = 55;
  static final long T_S1E8 = 56;
  static final long T_S2E1 = 2153;
  static final long T_S2E12 = 2164;
  static final long T_S4E35 = 2233;
  static final long F_S1E1 = 70;
  static final long F_S1E2 = 71;
  static final long F_S1E3 = 72;
  static final long H_S1E1 = 90;

  static final String NEXT_NOTICE = BotSettings.WaitNotice.DEFAULT.nextEpisodeText();
  static final String FINAL_NOTICE = BotSettings.WaitNotice.DEFAULT.finalEpisodeText();
  static final String SUPERVISOR_TOKEN = "example-bot-supervisor-token-for-tests";

  /** 대기 안내 §3.3 기본값 그대로의 JSON. */
  static final String WAIT_NOTICE =
      "{\"leadSec\":120,\"nextEpisodeText\":\"%s\",\"finalEpisodeText\":\"%s\"}"
          .formatted(NEXT_NOTICE, FINAL_NOTICE);

  /** 설정 S — T S1E1~S4E35, 「진격의 거인 정주행」, 다시 열기 켬, 앞당김 0, 대기 안내 기본값. */
  static final String SETTINGS_S = settings(T, T_S1E1, T_S4E35, "진격의 거인 정주행", WAIT_NOTICE);

  static final String RUN_OPENING =
      """
      {"status":"OPENING","connection":null,"endReason":null,"startedAt":"2026-10-21T08:00:00.000Z",
       "endedAt":null,"lastReportAt":null,"configVersion":1,"pendingConfigVersion":null,"room":null,
       "episode":null,"nextEpisode":null,"positionMs":null,"episodeLengthMs":null,"viewerCount":null,
       "roundIndex":null,"roundTotal":null}
      """;

  static final String RUN_RUNNING =
      """
      {"status":"RUNNING","connection":"CONNECTED","endReason":null,
       "startedAt":"2026-10-21T07:30:00.000Z","endedAt":null,"lastReportAt":"2026-10-21T07:59:50.000Z",
       "configVersion":1,"pendingConfigVersion":null,
       "room":{"roomId":"r_01a1","roomTitle":"진격의 거인 정주행","roomOpenedAt":"2026-10-21T07:30:05.000Z"},
       "episode":{"cowatchEpisodeId":55,"seasonNumber":1,"episodeNumber":7},
       "nextEpisode":{"cowatchEpisodeId":56,"seasonNumber":1,"episodeNumber":8},
       "positionMs":750000,"episodeLengthMs":1560000,"viewerCount":3,"roundIndex":7,"roundTotal":94}
      """;

  private static final MutableClock TEST_CLOCK = new MutableClock(NOW);

  @TestBean Clock clock;

  @MockitoBean BotSupervisorClient supervisor;
  @MockitoBean CoreSystemTokenClient coreTokenClient;

  @MockitoSpyBean AdminAuditLogRepository adminAuditLogRepository;
  @MockitoSpyBean MemberRepository memberRepository;
  @MockitoSpyBean MemberReader memberReader;
  @MockitoSpyBean CowatchBotCatalogReader catalogReader;
  @MockitoSpyBean CowatchTitleRepository titleRepository;
  @MockitoSpyBean SystemAccountRepository systemAccountRepository;
  @MockitoSpyBean UserProfileRepository userProfileRepository;
  @MockitoSpyBean NicknameRules nicknameRules;
  @MockitoSpyBean UuidV7 uuidV7;

  @LocalServerPort int port;

  @Autowired ObjectMapper objectMapper;
  @Autowired MeterRegistry meterRegistry;
  @Autowired DatabaseCleaner adminCleaner;
  @Autowired DataSource adminDataSource;

  @Autowired
  @Qualifier("coreDataSource")
  DataSource coreDataSource;

  @Autowired
  @Qualifier("cowatchDataSource")
  DataSource cowatchDataSource;

  JdbcClient adminDb;
  JdbcClient coreDb;
  JdbcClient cowatchDb;

  private final HttpClient http = HttpClient.newHttpClient();
  private String kypSession;

  static Clock clock() {
    return TEST_CLOCK;
  }

  /**
   * 케이스의 시계 — 로그인 전에 맞춘다. 로그인 뒤에 시계를 하루 넘게 옮기면 세션 만료(TTL P1D)로 401 이다. 계정 만들기·지우기 IT 는 {@link
   * #ACCOUNT_CLOCK}(SPEC-FDH-336-admin-be §4 공통 준비)으로 덮는다.
   */
  Instant startInstant() {
    return NOW;
  }

  @BeforeEach
  void prepare() throws Exception {
    TEST_CLOCK.setInstant(startInstant());
    adminDb = JdbcClient.create(adminDataSource);
    coreDb = JdbcClient.create(coreDataSource);
    cowatchDb = JdbcClient.create(cowatchDataSource);
    clearDatabases();
    AdminAccountFixtures.insertAll(adminDataSource);
    kypSession = login(AdminAccountFixtures.KYP);
    insertSystemAccount(A, "진격봇", 4213, joinedAt());
    insertSystemAccount(B, "프리렌봇", 120, joinedAt().plusSeconds(1));
    insertSystemAccount(C, "하이큐봇", 777, joinedAt().plusSeconds(2));
    insertCatalog();
  }

  @AfterEach
  void clearAfter() {
    clearDatabases();
  }

  private void clearDatabases() {
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
    new DatabaseCleaner(new JdbcTemplate(cowatchDataSource)).clear();
    adminCleaner.clear();
  }

  // ─────────────────────────── core 첫 RT ───────────────────────────

  /** core 첫 RT 성공 — 어느 계정이든 rt1. */
  void coreIssues() {
    when(coreTokenClient.issue(any())).thenReturn(new SystemTokenOutcome.Issued(RT1));
  }

  void coreAnswers(SystemTokenOutcome outcome) {
    when(coreTokenClient.issue(any())).thenReturn(outcome);
  }

  /** 응답 본문에 첫 RT 문자열과 토큰 키가 없다(FDH-320 케이스 125). */
  static void assertNoSecrets(HttpReply reply) {
    assertThat(reply.raw())
        .doesNotContain(RT1)
        .doesNotContain("\"refreshToken\"")
        .doesNotContain("\"accessToken\"");
  }

  /** 오류 본문에 옛 확장 칸이 없다(SPEC-FDH-336-admin-be 케이스 54, LD-8). */
  static void assertNoLegacyFields(HttpReply reply) {
    assertThat(reply.json().has("refreshTokenUsed")).as(reply.raw()).isFalse();
    assertThat(reply.json().has("loginState")).as(reply.raw()).isFalse();
  }

  // ─────────────────────────── 감독 응답 ───────────────────────────

  static String settings(long title, long start, long end, String roomTitle, String waitNotice) {
    return """
        {"cowatchTitleId":%d,"startCowatchEpisodeId":%d,"endCowatchEpisodeId":%d,
         "roomTitle":"%s","reopenAfterFinal":true,"endTrimSec":0,"waitNotice":%s}
        """
        .formatted(title, start, end, roomTitle, waitNotice);
  }

  static String runOff(String endReason) {
    return """
        {"status":"OFF","connection":null,"endReason":"%s","startedAt":"2026-10-21T07:00:00.000Z",
         "endedAt":"2026-10-21T07:40:00.000Z","lastReportAt":"2026-10-21T07:39:50.000Z",
         "configVersion":1,"pendingConfigVersion":null,"room":null,"episode":null,"nextEpisode":null,
         "positionMs":null,"episodeLengthMs":null,"viewerCount":null,"roundIndex":null,"roundTotal":null}
        """
        .formatted(endReason);
  }

  static String botJson(UUID botId, UUID account, String settings, String run) {
    return botJson(botId, account, settings, 1, run);
  }

  static String botJson(UUID botId, UUID account, String settings, long configVersion, String run) {
    return """
        {"botId":"%s","userUid":"%s","settings":%s,"configVersion":%d,
         "createdAt":"2026-10-21T06:00:00.000Z","createdBy":"admin-example2",
         "updatedAt":"2026-10-21T06:30:00.000Z","updatedBy":"admin-example3","run":%s}
        """
        .formatted(botId, account, settings, configVersion, run);
  }

  /** 봇 X(계정 A·설정 S). */
  static String botX(String run) {
    return botJson(X, A, SETTINGS_S, run);
  }

  JsonNode json(String raw) {
    return objectMapper.readTree(raw);
  }

  /** 감독 {@code GET /bots} 응답. */
  void listing(String... bots) {
    when(supervisor.listBots())
        .thenReturn(
            Reply.ok(
                new BotsPage(INSTANCE, STARTED, Arrays.stream(bots).map(this::json).toList())));
  }

  /** 감독 {@code GET /bots/{botId}} 응답. */
  void detailing(UUID botId, String bot, String... records) {
    when(supervisor.getBot(botId))
        .thenReturn(
            Reply.ok(
                new BotPage(
                    INSTANCE,
                    STARTED,
                    json(bot),
                    Arrays.stream(records).map(this::json).toList())));
  }

  /** 감독을 쓸 수 없음 — 일곱 경로 모두. */
  void supervisorDown() {
    when(supervisor.listBots()).thenReturn(Reply.of(Outcome.UNAVAILABLE));
    when(supervisor.getBot(any())).thenReturn(Reply.of(Outcome.UNAVAILABLE));
    when(supervisor.createBot(any(), any(), any(), any()))
        .thenReturn(Reply.of(Outcome.UNAVAILABLE));
    when(supervisor.startBot(any(), any())).thenReturn(Reply.of(Outcome.UNAVAILABLE));
    when(supervisor.stopBot(any())).thenReturn(Reply.of(Outcome.UNAVAILABLE));
    when(supervisor.updateSettings(any(), any(), any(), any()))
        .thenReturn(Reply.of(Outcome.UNAVAILABLE));
    when(supervisor.deleteBot(any())).thenReturn(Reply.of(Outcome.UNAVAILABLE));
  }

  /** 감독 202 본문 — 그 봇 원문. */
  Reply<Accepted> accepted(String bot) {
    return Reply.ok(new Accepted(INSTANCE, json(bot)));
  }

  /** 봇 추가 202 — 받은 설정·계정으로 X 를 만들고 {@code OPENING}. */
  void createAccepts() {
    when(supervisor.createBot(any(), any(), any(), any()))
        .thenAnswer(
            invocation -> {
              UUID account = invocation.getArgument(0);
              BotSettings settings = invocation.getArgument(2);
              return accepted(
                  botJson(X, account, objectMapper.writeValueAsString(settings), RUN_OPENING));
            });
  }

  // ─────────────────────────── HTTP ───────────────────────────

  /** 응답 한 건 — 본문이 JSON 객체가 아니면 {@code json}이 null 이다. */
  record HttpReply(int status, String raw, JsonNode json) {

    String type() {
      return json == null ? null : json.path("type").asString();
    }

    JsonNode path(String dotted) {
      JsonNode node = json;
      for (String part : dotted.split("\\.")) {
        node = node.path(part);
      }
      return node;
    }
  }

  HttpReply admin(String method, String path, String body) {
    return send(method, path, body, "application/json", kypSession);
  }

  HttpReply anonymous(String method, String path, String body) {
    return send(method, path, body, "application/json", null);
  }

  /** 봇 추가 본문 — 고른 계정과 설정 원문. */
  static String createBody(UUID account, String settings) {
    return "{\"accountUid\":\"%s\",\"settings\":%s}".formatted(account, settings);
  }

  private HttpReply send(
      String method, String path, String body, String contentType, String cookie) {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", contentType)
            .method(
                method,
                body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body));
    if (cookie != null) {
      request.header("Cookie", cookie);
    }
    try {
      HttpResponse<String> response =
          http.send(request.build(), HttpResponse.BodyHandlers.ofString());
      String raw = response.body();
      JsonNode json = null;
      if (raw != null && !raw.isBlank() && raw.strip().startsWith("{")) {
        json = objectMapper.readTree(raw);
      }
      return new HttpReply(response.statusCode(), raw, json);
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

  // ─────────────────────────── SQL 픽스처 ───────────────────────────

  long userIdOf(UUID uid) {
    return coreDb
        .sql("SELECT id FROM users WHERE uid = :uid")
        .param("uid", uid)
        .query(Long.class)
        .single();
  }

  /**
   * 시스템 계정 한 벌(SPEC-FDH-336-admin-be §4 {@code insertSystemAccount}) — {@code kind} SYSTEM, 프로필은
   * 닉네임·코드만.
   *
   * @return {@code users.id}
   */
  long insertSystemAccount(UUID uid, String nickname, long nicknameCode, Instant createdAt) {
    long userId =
        coreDb
            .sql(
                """
                INSERT INTO users (uid, name, kind, created_at, updated_at)
                VALUES (:uid, :name, 'SYSTEM', :at, :at) RETURNING id
                """)
            .param("uid", uid)
            .param("name", nickname)
            .param("at", Timestamp.from(createdAt))
            .query(Long.class)
            .single();
    coreDb
        .sql(
            """
            INSERT INTO user_profiles (user_id, nickname, nickname_code, created_at, updated_at)
            VALUES (:userId, :nickname, :code, :at, :at)
            """)
        .param("userId", userId)
        .param("nickname", nickname)
        .param("code", nicknameCode)
        .param("at", Timestamp.from(createdAt))
        .update();
    return userId;
  }

  /** 지운 시스템 계정 D(지움봇 #000999). */
  void insertDeletedAccountD() {
    insertSystemAccount(D, "지움봇", 999, joinedAt().minusSeconds(60));
    withdraw(D);
  }

  /** 회원 M 아리스 #052781 — 자격 증명·이메일 있음. */
  void insertMemberM() {
    insertMember(M, "아리스", 52_781);
    long userId = userIdOf(M);
    long credentialId =
        coreDb
            .sql(
                """
                INSERT INTO credential (user_id, provider, provider_user_id)
                VALUES (:userId, 'GOOGLE', 'g-aris') RETURNING id
                """)
            .param("userId", userId)
            .query(Long.class)
            .single();
    coreDb
        .sql(
            """
            INSERT INTO user_email (user_id, credential_id, email, verified, verified_at)
            VALUES (:userId, :credentialId, 'aris@example.com', true, now())
            """)
        .param("userId", userId)
        .param("credentialId", credentialId)
        .update();
  }

  /** 회원 한 벌(kind 기본값 MEMBER) — 계정·프로필. */
  void insertMember(UUID uid, String nickname, long nicknameCode) {
    long userId = insertUser(uid);
    coreDb
        .sql(
            """
            INSERT INTO user_profiles (user_id, birth_date, country_code, gender, nickname,
                                       nickname_code, created_at, updated_at)
            VALUES (:userId, :birthDate, 'KR', 'FEMALE', :nickname, :code, :at, :at)
            """)
        .param("userId", userId)
        .param("birthDate", LocalDate.of(2000, 1, 1))
        .param("nickname", nickname)
        .param("code", nicknameCode)
        .param("at", Timestamp.from(joinedAt()))
        .update();
  }

  /** 프로필 없는 계정. */
  long insertUser(UUID uid) {
    return coreDb
        .sql(
            """
            INSERT INTO users (uid, name, created_at, updated_at)
            VALUES (:uid, '봇', :at, :at) RETURNING id
            """)
        .param("uid", uid)
        .param("at", Timestamp.from(joinedAt()))
        .query(Long.class)
        .single();
  }

  static Instant joinedAt() {
    return NOW.minus(Duration.ofDays(30));
  }

  void withdraw(UUID uid) {
    coreDb
        .sql("UPDATE users SET deleted_at = :at WHERE uid = :uid")
        .param("at", Timestamp.from(NOW.minus(Duration.ofDays(1))))
        .param("uid", uid)
        .update();
  }

  void deleteProfile(UUID uid) {
    coreDb.sql("DELETE FROM user_profiles WHERE user_id = :id").param("id", userIdOf(uid)).update();
  }

  /** 운영팀이 작품을 지움 — 지운 작품은 공개일 수 없다(cowatch_title 제약). */
  void deleteTitle(long titleId) {
    cowatchDb
        .sql("UPDATE cowatch_title SET deleted_at = now(), published = false WHERE id = :id")
        .param("id", titleId)
        .update();
  }

  void deleteEpisode(long episodeId) {
    cowatchDb
        .sql("UPDATE cowatch_episode SET deleted_at = now() WHERE id = :id")
        .param("id", episodeId)
        .update();
  }

  private void insertCatalog() {
    insertTitle(T, 1429, "진격의 거인", true);
    insertTitle(F, 209_867, "장송의 프리렌", true);
    insertTitle(H, 45_782, "하이큐!!", false);
    List<String> rows = new ArrayList<>();
    int[] seasons = {13, 12, 34, 35};
    long id = T_S1E1;
    int cumulative = 1;
    for (int season = 1; season <= seasons.length; season++) {
      if (season == 2) {
        id = T_S2E1;
      }
      for (int number = 1; number <= seasons[season - 1]; number++) {
        rows.add(
            episodeRow(
                id,
                T,
                season,
                number,
                cumulative++,
                "%d기 %d화".formatted(season, number),
                80_000 + id,
                1560));
        id++;
      }
    }
    rows.add(episodeRow(F_S1E1, F, 1, 1, 1, "모험의 끝", 81_001L, 1440));
    rows.add(episodeRow(F_S1E2, F, 1, 2, 2, "마법 같은 거", null, 1440));
    rows.add(episodeRow(F_S1E3, F, 1, 3, 3, "사람을 죽이는 마법", 81_003L, 1440));
    rows.add(episodeRow(H_S1E1, H, 1, 1, 1, "끝과 시작", 82_001L, 1440));
    cowatchDb
        .sql(
            """
            INSERT INTO cowatch_episode (id, cowatch_title_id, season_number, episode_number,
                                         cumulative_number, title_ko, runtime_sec, runtime_source,
                                         netflix_video_id, netflix_title_ref, link_source,
                                         tmdb_season_number, tmdb_episode_number,
                                         auto_season_number, auto_episode_number)
            VALUES
            """
                + String.join(",\n", rows))
        .update();
    // 읽기는 새 링크 표만 본다 — 옛 모양 행을 V27 옮기기와 같은 문장으로 새 표에 옮긴다(SPEC-FDH-409-admin §5.5).
    CowatchLegacyLinks.copyToOttTables(cowatchDb);
  }

  private void insertTitle(long id, long tmdbId, String titleKo, boolean published) {
    cowatchDb
        .sql(
            """
            INSERT INTO cowatch_title (id, tmdb_id, title_ko, published, kind)
            VALUES (:id, :tmdb, :titleKo, :published, 'TV')
            """)
        .param("id", id)
        .param("tmdb", tmdbId)
        .param("titleKo", titleKo)
        .param("published", published)
        .update();
    cowatchDb
        .sql(
            """
            INSERT INTO cowatch_netflix_title (id, cowatch_title_id, netflix_title_id, found_by,
                                               attach_order)
            VALUES (:id, :id, :netflix, 'WIKIDATA', 1)
            """)
        .param("id", id)
        .param("netflix", 70_000_000 + id)
        .update();
  }

  private static String episodeRow(
      long id,
      long titleId,
      int season,
      int number,
      int cumulative,
      String titleKo,
      Long videoId,
      int runtimeSec) {
    return "(%d, %d, %d, %d, %d, '%s', %d, 'TMDB', %s, %s, %s, %d, %d, %d, %d)"
        .formatted(
            id,
            titleId,
            season,
            number,
            cumulative,
            titleKo,
            runtimeSec,
            videoId == null ? "NULL" : videoId.toString(),
            videoId == null ? "NULL" : String.valueOf(titleId),
            videoId == null ? "NULL" : "'AUTO'",
            season,
            number,
            season,
            number);
  }

  // ─────────────────────────── 감사 ───────────────────────────

  long auditCount() {
    return adminDb.sql("SELECT count(*) FROM admin_audit_log").query(Long.class).single();
  }

  long auditCount(String action) {
    return adminDb
        .sql("SELECT count(*) FROM admin_audit_log WHERE action = :action")
        .param("action", action)
        .query(Long.class)
        .single();
  }

  /** 감사 한 줄(가장 최근) — {@code detail}은 JSON. */
  Map<String, Object> lastAudit() {
    return adminDb
        .sql(
            """
            SELECT action, target_type, target_id, target_label, actor_name, detail::text AS detail
              FROM admin_audit_log ORDER BY id DESC LIMIT 1
            """)
        .query()
        .singleRow();
  }

  JsonNode lastAuditDetail() {
    return json((String) lastAudit().get("detail"));
  }
}
