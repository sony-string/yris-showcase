package com.yris.core.users;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.jayway.jsonpath.JsonPath;
import com.yris.core.common.observability.LangfuseExporter;
import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.support.GoogleOAuthStub;
import com.yris.core.support.OpenAiDecisionsStub;
import com.yris.core.testsupport.CapturedLogs;
import com.yris.core.testsupport.LangfuseOtelStub;
import com.yris.core.users.repository.NicknameAiTraceRepository;
import com.yris.core.users.service.NicknameAiJudge;
import com.yris.core.users.service.NicknameAiProperties;
import com.yris.core.users.service.NicknameAiThresholds;
import com.yris.core.users.service.NicknameAiTracePurgeJob;
import com.yris.core.users.service.NicknameAiTracePurgeProperties;
import com.yris.core.users.service.NicknameAiTraceRecorder;
import com.yris.core.users.service.NicknameAttemptLimitSettings;
import com.yris.core.users.service.UserProfileService;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 닉네임 판정 스위치가 켜진 저장 계약(SPEC-FDH-327-api) — 차단은 금칙어 차단과 같은 422, 판정 실패는 503, 판정 순서(문자 검사 → 거절 시도 한도 →
 * 12시간 제한 → 목록 → AI), 거절 시도 한도(회원별 횟수 키·설정 해시), 판정 한 번 전체 5초, 12시간 제한과 동시 저장의 재확인, 통과한 판정의 점수
 * 행({@code nickname_ai_review}), Langfuse 기록 ID 장부({@code nickname_ai_trace})와 탈퇴 회원 기록 삭제 잡.
 *
 * <p>판정은 OpenAI 대신 {@link OpenAiDecisionsStub}이 받는다. 실제 HTTP를 타므로 설정 바인딩·키 헤더·요청 본문까지 함께 본다. 켜짐 설정이
 * 기본 통합 테스트와 달라 컨텍스트가 하나 더 뜬다.
 *
 * <p>Langfuse 기록도 같은 컨텍스트에서 켜고 {@link LangfuseOtelStub}이 받는다 — 컨텍스트를 하나 더 늘리지 않으려고 이 클래스 전체에 켠다.
 * 기록은 비동기라 앞 케이스의 기록이 늦게 올 수 있어, 기록을 보는 케이스는 자기 계정의 {@code uid}로 골라 센다.
 *
 * <p>질문별 기준값({@link NicknameAiThresholds})은 컨테이너 Redis의 해시에서 읽는다. 기준값 읽기는 인스턴스마다 마지막 값을 기억하므로,
 * 케이스마다 세 칸을 설정값과 같은 0.7로 먼저 적어 둔다 — 앞 케이스가 바꾼 값이 마지막 값으로 남아 다음 케이스를 흔들지 않는다. 끝나면 해시를 지워 다른 클래스에
 * 남기지 않는다.
 *
 * <p>거절 시도 한도도 같은 방식이다: 설정 해시({@value NicknameAttemptLimitSettings#KEY})에 기본값(10번·60분)을 먼저 적어 두고,
 * 회원별 횟수 키를 지운다. 횟수 키는 회원 번호로 짓는데 계정 정리가 번호를 처음부터 다시 쓰므로 앞 케이스의 키가 다음 케이스의 회원에게 붙지 않게 해야 한다. 끝나면 둘
 * 다 지운다.
 */
@TestPropertySource(
    properties = {
      "yris.users.nickname-ai.enabled=true",
      "yris.users.nickname-ai.api-key=" + NicknameAiIntegrationTest.API_KEY,
      "yris.observability.langfuse.enabled=true",
      "yris.observability.langfuse.public-key=" + NicknameAiIntegrationTest.LANGFUSE_PUBLIC_KEY,
      "yris.observability.langfuse.secret-key=" + NicknameAiIntegrationTest.LANGFUSE_SECRET_KEY
    })
class NicknameAiIntegrationTest extends AuthIntegrationTestSupport {

  static final String API_KEY = "sk-integration-test-key";
  static final String LANGFUSE_PUBLIC_KEY = "pk-lf-integration-test";
  static final String LANGFUSE_SECRET_KEY = "sk-lf-integration-test";

  private static final LangfuseOtelStub LANGFUSE = LangfuseOtelStub.start();

  private static final String PROFILE = "/v1/users/me/profile";

  /** 비동기 기록이 «오지 않았다»를 보는 대기 — 회원가입 알림 통합 테스트와 같은 값이다. */
  private static final Duration QUIET = Duration.ofMillis(500);

  /** Redis를 멈춰 두는 시간 — 기준값 읽기 제한 시간(200ms)보다 넉넉히 길고, 뒤 케이스를 오래 붙잡지 않는다. */
  private static final Duration PAUSE = Duration.ofMillis(1500);

  /** 금칙어 목록에 걸리는 닉네임 — AI까지 가지 않아야 한다. */
  private static final String FORBIDDEN_NICKNAME = "바보짱";

  @DynamicPropertySource
  static void openAiStub(DynamicPropertyRegistry registry) {
    OpenAiDecisionsStub.register(registry);
    registry.add("yris.observability.langfuse.base-url", LANGFUSE::baseUrl);
  }

  @Autowired private StringRedisTemplate redisTemplate;
  @Autowired private NicknameAiThresholds nicknameAiThresholds;
  @Autowired private LettuceConnectionFactory sharedRedisConnectionFactory;
  @Autowired private NicknameAiTraceRecorder nicknameAiTraceRecorder;
  @Autowired private NicknameAiTracePurgeJob tracePurgeJob;
  @Autowired private NicknameAiTraceRepository traceRepository;
  @Autowired private LangfuseExporter langfuseExporter;

  @Autowired
  @Qualifier("transactionManager")
  private PlatformTransactionManager transactionManager;

  @BeforeEach
  void resetStub() {
    OpenAiDecisionsStub.reset();
    LANGFUSE.respondToDeleteWith(200);
    setThresholds("0.7", "0.7", "0.7");
    setAttemptLimit("10", "60");
    clearRejectionCounts();
  }

  @AfterEach
  void clearThresholds() {
    redisTemplate.delete(NicknameAiThresholds.KEY);
    redisTemplate.delete(NicknameAttemptLimitSettings.KEY);
    clearRejectionCounts();
  }

  @Test
  @DisplayName("AI가 낮게 보면 저장하고, 요청에 키·모델·닉네임 줄·질문 셋(부적절·정치·사칭)을 싣는다")
  void savesWhenAiPasses() {
    String accessToken = signedUpSession();
    OpenAiDecisionsStub.answerProbability(0.1);

    assertThat(putProfile(accessToken, profileBody("아리스"))).hasStatusOk();

    assertThat(data.profileRow(userId()).get("nickname")).isEqualTo("아리스");
    List<OpenAiDecisionsStub.Received> received = OpenAiDecisionsStub.received();
    assertThat(received).hasSize(1);
    OpenAiDecisionsStub.Received request = received.getFirst();
    assertThat(request.authorization()).isEqualTo("Bearer " + API_KEY);
    assertThat((String) JsonPath.read(request.body(), "$.model")).isEqualTo("gpt-6-luna");
    assertThat((String) JsonPath.read(request.body(), "$.input")).isEqualTo("Nickname: 아리스");
    assertThat((List<?>) JsonPath.read(request.body(), "$.questions")).hasSize(3);
    List<String> types = JsonPath.read(request.body(), "$.questions[*].type");
    List<String> names = JsonPath.read(request.body(), "$.questions[*].name");
    assertThat(types).containsExactly("predicate", "predicate", "predicate");
    assertThat(names)
        .containsExactly("inappropriate_nickname", "political_nickname", "impersonation_nickname");
  }

  @Test
  @DisplayName("영문 구간이 한글로 읽히면 요청 입력에 자판 읽기 줄이 붙는다")
  void sendsKeyboardReadingLine() {
    String accessToken = signedUpSession();
    OpenAiDecisionsStub.answerProbability(0.1);

    assertThat(putProfile(accessToken, profileBody("dkssud"))).hasStatusOk();

    assertThat((String) JsonPath.read(OpenAiDecisionsStub.received().getFirst().body(), "$.input"))
        .isEqualTo("Nickname: dkssud\nRead as Korean 2-set keyboard input: 안녕");
  }

  @Test
  @DisplayName("정치 질문만 기준값 이상이어도 422이고 본문이 금칙어 차단과 같다")
  void politicalRejectionLooksLikeForbiddenWordRejection() {
    String accessToken = signedUpSession();
    OpenAiDecisionsStub.answerProbabilities(0.01, 0.95, 0.01);
    Map<String, Object> before = data.profileRow(userId());

    MvcTestResult byAi = putProfile(accessToken, profileBody("아리스"));
    MvcTestResult byWordList = putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME));

    assertThat(byAi).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
    assertThat(bodyOf(byAi)).isEqualTo(bodyOf(byWordList));
    assertThat(data.profileRow(userId())).isEqualTo(before);
  }

  @Test
  @DisplayName("사칭 질문만 기준값 이상이어도 422이고 본문이 금칙어 차단과 같다")
  void impersonationRejectionLooksLikeForbiddenWordRejection() {
    String accessToken = signedUpSession();
    OpenAiDecisionsStub.answerProbabilities(0.01, 0.01, 0.95);
    Map<String, Object> before = data.profileRow(userId());

    MvcTestResult byAi = putProfile(accessToken, profileBody("아리스"));
    MvcTestResult byWordList = putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME));

    assertThat(byAi).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
    assertThat(bodyOf(byAi)).isEqualTo(bodyOf(byWordList));
    assertThat(data.profileRow(userId())).isEqualTo(before);
  }

  @Test
  @DisplayName("예약어(운영진 사칭)에 걸리면 금칙어와 같은 422이고 AI를 부르지 않는다")
  void reservedWordsStopAtWordList() {
    String accessToken = signedUpSession();

    MvcTestResult byReserved = putProfile(accessToken, profileBody("Yris운영자"));
    MvcTestResult byForbidden = putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME));

    assertThat(byReserved).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
    assertThat(bodyOf(byReserved)).isEqualTo(bodyOf(byForbidden));
    for (String nickname : List.of("운영자", "YRIS", "admin", "dnsdudwk")) {
      assertThat(putProfile(accessToken, profileBody(nickname)))
          .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
    }
    assertThat(OpenAiDecisionsStub.received()).isEmpty();
  }

  @Test
  @DisplayName("영문 자판으로 친 금칙어는 실제 목록의 금칙어 층에서 422이고 AI를 부르지 않는다")
  void keyboardTypedForbiddenWordsStopAtWordList() {
    String accessToken = signedUpSession();

    for (String nickname : List.of("Tlqkf", "qudtls", "rotoRl", "Tlqkfsus")) {
      assertThat(putProfile(accessToken, profileBody(nickname)))
          .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
    }

    assertThat(OpenAiDecisionsStub.received()).isEmpty();
  }

  @Test
  @DisplayName("AI가 기준값 이상이면 422이고 본문이 금칙어 차단과 글자 하나 다르지 않다")
  void aiRejectionLooksLikeForbiddenWordRejection() {
    // 어느 층에서 걸렸는지 응답에 드러내지 않는다 — 걸린 사유는 로그만 안다.
    String accessToken = signedUpSession();
    OpenAiDecisionsStub.answerProbability(0.95);
    Map<String, Object> before = data.profileRow(userId());

    MvcTestResult byAi = putProfile(accessToken, profileBody("아리스"));
    MvcTestResult byWordList = putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME));

    assertThat(byAi).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
    assertThat(byAi).bodyJson().extractingPath("$.type").isEqualTo("nickname-rejected");
    assertThat(bodyOf(byAi)).isEqualTo(bodyOf(byWordList));
    assertThat(data.profileRow(userId())).isEqualTo(before);
  }

  @Test
  @DisplayName("AI 서버가 5xx면 503 nickname-check-unavailable이고 원인을 싣지 않으며 행이 움직이지 않는다")
  void unavailableBlocksSave() {
    String accessToken = signedUpSession();
    OpenAiDecisionsStub.failWith(500);
    Map<String, Object> before = data.profileRow(userId());

    MvcTestResult result = putProfile(accessToken, profileBody("아리스"));

    assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
    assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("nickname-check-unavailable");
    assertThat(result).bodyJson().extractingPath("$.status").isEqualTo(503);
    assertThat(result).bodyJson().extractingPath("$.detail").asString().isNotBlank();
    assertThat(result).bodyText().doesNotContain("stub failure").doesNotContain("500");
    assertThat(data.profileRow(userId())).isEqualTo(before);
  }

  @Test
  @DisplayName("금칙어에 걸리면 AI를 부르지 않는다")
  void skipsAiWhenWordListRejects() {
    String accessToken = signedUpSession();

    assertThat(putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME)))
        .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);

    assertThat(OpenAiDecisionsStub.received()).isEmpty();
  }

  @Test
  @DisplayName("닉네임이 그대로면 AI를 부르지 않는다")
  void skipsAiWhenNicknameIsUnchanged() {
    String accessToken = signedUpSession();
    String nickname = (String) data.profileRow(userId()).get("nickname");

    assertThat(putProfile(accessToken, profileBody(nickname))).hasStatusOk();

    assertThat(OpenAiDecisionsStub.received()).isEmpty();
  }

  @Test
  @DisplayName("12시간 제한에 걸리면 AI를 부르지 않는다")
  void skipsAiWhenCooldownRejects() {
    String accessToken = signedUpSession();
    assertThat(putProfile(accessToken, profileBody("냐옹"))).hasStatusOk();
    assertThat(putProfile(accessToken, profileBody("야옹"))).hasStatusOk();

    assertThat(putProfile(accessToken, profileBody("아리스"))).hasStatus(HttpStatus.TOO_MANY_REQUESTS);

    assertThat(OpenAiDecisionsStub.received()).hasSize(2);
  }

  @Test
  @DisplayName("동시에 온 두 변경이 함께 판정을 통과해도 쓰는 시점에 다시 확인해 하나만 저장한다")
  void concurrentChangesPassCooldownOnlyOnce() throws Exception {
    // 변경 1회 뒤라 두 요청 모두 읽을 때는 제한 밖이다. 스텁이 두 판정 요청을 함께 붙잡아 두 저장이 판정 단계에 같이 있는 순간을 만든다.
    // 쓰기 트랜잭션의 행 잠금을 빼면 이 케이스는 [200, 200]으로 깨진다(실측) — 둘 다 변경 1회를 읽고 통과한다.
    String accessToken = signedUpSession();
    assertThat(putProfile(accessToken, profileBody("냐옹"))).hasStatusOk();
    OpenAiDecisionsStub.holdUntil(2);

    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      CompletableFuture<Integer> first =
          CompletableFuture.supplyAsync(() -> statusOf(accessToken, "야옹"), pool);
      CompletableFuture<Integer> second =
          CompletableFuture.supplyAsync(() -> statusOf(accessToken, "아리스"), pool);

      assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(200, 429);
    } finally {
      pool.shutdownNow();
    }
    assertThat(OpenAiDecisionsStub.received()).hasSize(3);
    assertThat(data.profileRow(userId()).get("nickname_change_count")).isEqualTo(2);
  }

  @Test
  @DisplayName("AI가 통과시킨 변경은 점수 행을 미확인으로 남긴다 — 새 닉네임·점수 셋·max_score·기준값·판정 시각")
  void recordsScoresOnPass() {
    String accessToken = signedUpSession();
    OpenAiDecisionsStub.answerProbabilities(0.12, 0.34, 0.05);
    Instant before = Instant.now();

    assertThat(putProfile(accessToken, profileBody("아리스"))).hasStatusOk();

    Instant after = Instant.now();
    Map<String, Object> row = data.nicknameAiReviewRow(userId());
    assertThat(row)
        .containsEntry("user_profile_id", data.profileRow(userId()).get("id"))
        .containsEntry("nickname", "아리스")
        .containsEntry("inappropriate", new BigDecimal("0.1200"))
        .containsEntry("political", new BigDecimal("0.3400"))
        .containsEntry("impersonation", new BigDecimal("0.0500"))
        .containsEntry("max_score", new BigDecimal("0.3400"))
        .containsEntry("inappropriate_threshold", new BigDecimal("0.700"))
        .containsEntry("political_threshold", new BigDecimal("0.700"))
        .containsEntry("impersonation_threshold", new BigDecimal("0.700"))
        .containsEntry("status", "UNREVIEWED")
        .containsEntry("reviewed_at", null)
        .containsEntry("reviewed_by", null)
        .containsEntry("reviewed_via", null);
    // DB는 마이크로초까지만 담는다 — 경계는 밀리초 여유로 본다.
    assertThat(instantOf(row.get("judged_at")))
        .isBetween(before.minusMillis(1), after.plusMillis(1));
  }

  @Test
  @DisplayName("다시 바꾸면 새 점수로 덮어쓰고, 어드민이 확인해 둔 행도 미확인으로 돌아간다")
  void overwritesScoresAndResetsReviewOnNextChange() {
    String accessToken = signedUpSession();
    OpenAiDecisionsStub.answerProbabilities(0.12, 0.34, 0.05);
    assertThat(putProfile(accessToken, profileBody("아리스"))).hasStatusOk();
    Instant firstJudgedAt = instantOf(data.nicknameAiReviewRow(userId()).get("judged_at"));
    data.confirmNicknameAiReview(userId());
    assertThat(data.nicknameAiReviewRow(userId()))
        .containsEntry("status", "REVIEWED")
        .containsEntry("reviewed_via", "CONFIRM");
    OpenAiDecisionsStub.answerProbabilities(0.2, 0.1, 0.3);

    // 발급 이름에서 처음 바꾼 변경은 제한을 남기지 않아 두 번째 변경이 곧바로 된다.
    assertThat(putProfile(accessToken, profileBody("야옹"))).hasStatusOk();

    Map<String, Object> row = data.nicknameAiReviewRow(userId());
    assertThat(row)
        .containsEntry("nickname", "야옹")
        .containsEntry("inappropriate", new BigDecimal("0.2000"))
        .containsEntry("political", new BigDecimal("0.1000"))
        .containsEntry("impersonation", new BigDecimal("0.3000"))
        .containsEntry("max_score", new BigDecimal("0.3000"))
        .containsEntry("status", "UNREVIEWED")
        .containsEntry("reviewed_at", null)
        .containsEntry("reviewed_by", null)
        .containsEntry("reviewed_via", null);
    assertThat(instantOf(row.get("judged_at"))).isAfterOrEqualTo(firstJudgedAt);
  }

  @Test
  @DisplayName("판정에 걸려 거절된 시도(AI 422·판정 불가 503·금칙어 422)는 점수 행을 만들지 않는다")
  void rejectedAttemptsLeaveNoRow() {
    String accessToken = signedUpSession();

    OpenAiDecisionsStub.answerProbabilities(0.01, 0.95, 0.01);
    assertThat(putProfile(accessToken, profileBody("아리스")))
        .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
    OpenAiDecisionsStub.failWith(500);
    assertThat(putProfile(accessToken, profileBody("아리스")))
        .hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
    assertThat(putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME)))
        .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);

    assertThat(data.nicknameAiReviewRow(userId())).isNull();
  }

  @Test
  @DisplayName("거절된 시도와 같은 닉네임 저장은 앞서 남은 점수 행을 건드리지 않는다")
  void rejectedOrUnchangedSavesKeepEarlierRow() {
    String accessToken = signedUpSession();
    OpenAiDecisionsStub.answerProbabilities(0.12, 0.34, 0.05);
    assertThat(putProfile(accessToken, profileBody("아리스"))).hasStatusOk();
    data.confirmNicknameAiReview(userId());
    Map<String, Object> before = data.nicknameAiReviewRow(userId());

    OpenAiDecisionsStub.answerProbability(0.95);
    assertThat(putProfile(accessToken, profileBody("야옹")))
        .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
    OpenAiDecisionsStub.failWith(503);
    assertThat(putProfile(accessToken, profileBody("야옹")))
        .hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
    assertThat(
            putProfile(
                accessToken, "{\"nickname\":\"아리스\",\"gender\":\"FEMALE\",\"countryCode\":\"JP\"}"))
        .hasStatusOk();

    assertThat(data.profileRow(userId()).get("gender")).isEqualTo("FEMALE");
    assertThat(data.nicknameAiReviewRow(userId())).isEqualTo(before);
  }

  @Test
  @DisplayName("기준값은 질문마다 Redis 값을 쓴다 — 정치 0.5면 정치 0.6에서 422다(설정값 0.7보다 낮다)")
  void rejectsByPerQuestionThresholdFromRedis() {
    String accessToken = signedUpSession();
    setThresholds("0.7", "0.5", "0.7");
    OpenAiDecisionsStub.answerProbabilities(0.6, 0.6, 0.6);

    assertThat(putProfile(accessToken, profileBody("아리스")))
        .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
  }

  @Test
  @DisplayName("기준값이 높으면 설정값 이상이어도 통과하고, 점수 행에는 그 판정의 질문별 기준값 셋이 칸마다 남는다")
  void passesAboveDefaultAndRecordsPerQuestionThresholds() {
    String accessToken = signedUpSession();
    setThresholds("0.9", "0.75", "0.8");
    OpenAiDecisionsStub.answerProbabilities(0.85, 0.72, 0.05);

    assertThat(putProfile(accessToken, profileBody("아리스"))).hasStatusOk();

    assertThat(data.nicknameAiReviewRow(userId()))
        .containsEntry("inappropriate", new BigDecimal("0.8500"))
        .containsEntry("political", new BigDecimal("0.7200"))
        .containsEntry("inappropriate_threshold", new BigDecimal("0.900"))
        .containsEntry("political_threshold", new BigDecimal("0.750"))
        .containsEntry("impersonation_threshold", new BigDecimal("0.800"));
  }

  @Test
  @DisplayName("Langfuse 메타에 그 판정이 쓴 질문별 기준값과 출처를 싣는다 — 잘못된 칸·없는 칸은 마지막 값으로 물러선다")
  void recordsThresholdsInLangfuse() {
    String accessToken = signedUpSession();
    String uid = data.uidOf(userId()).toString();
    // 0.7 셋을 한 번 읽어 마지막 값으로 기억시킨 뒤 칸을 바꾼다.
    nicknameAiThresholds.snapshot();
    redisTemplate.delete(NicknameAiThresholds.KEY);
    redisTemplate.opsForHash().put(NicknameAiThresholds.KEY, "inappropriate", "0.65");
    redisTemplate.opsForHash().put(NicknameAiThresholds.KEY, "political", "not-a-number");
    OpenAiDecisionsStub.answerProbability(0.1);

    assertThat(putProfile(accessToken, profileBody("아리스"))).hasStatusOk();

    await().atMost(Duration.ofSeconds(5)).until(() -> tracesOf(uid).size() == 1);
    Map<String, String> attributes = attributesOf(tracesOf(uid).getFirst().body());
    String thresholds = attributes.get("langfuse.observation.metadata.thresholds");
    String sources = attributes.get("langfuse.observation.metadata.thresholdSources");
    assertThat((Double) JsonPath.read(thresholds, "$.inappropriate")).isEqualTo(0.65);
    assertThat((Double) JsonPath.read(thresholds, "$.political")).isEqualTo(0.7);
    assertThat((Double) JsonPath.read(thresholds, "$.impersonation")).isEqualTo(0.7);
    assertThat((String) JsonPath.read(sources, "$.inappropriate")).isEqualTo("redis");
    // 잘못된 칸·지운 칸은 마지막 값(0.7)으로 물러선다.
    assertThat((String) JsonPath.read(sources, "$.political")).isEqualTo("last-known");
    assertThat((String) JsonPath.read(sources, "$.impersonation")).isEqualTo("last-known");
    assertThat(attributes).doesNotContainKey("langfuse.observation.metadata.threshold");
  }

  @Test
  @DisplayName("Redis가 멈추면 짧은 제한 시간 안에 마지막 값으로 물러서고, 풀리면 다시 Redis 값을 쓴다 — 공용 연결의 제한 시간은 그대로다")
  void stalledRedisFallsBackWithinBound() {
    setThresholds("0.6", "0.5", "0.4");
    assertThat(nicknameAiThresholds.snapshot().sources().values()).containsOnly("redis");

    // CLIENT PAUSE — 서버가 이 시간 동안 모든 클라이언트의 명령을 붙잡는다. 연결은 살아 있고 답만 오지 않는 Redis다.
    redisTemplate.execute(
        (RedisCallback<Object>) connection -> pause(connection, PAUSE.toMillis()));
    long started = System.nanoTime();
    NicknameAiThresholds.Snapshot stalled = nicknameAiThresholds.snapshot();
    Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

    assertThat(elapsed).isLessThan(Duration.ofSeconds(1));
    assertThat(stalled.values())
        .containsExactly(
            Map.entry("inappropriate", 0.6),
            Map.entry("political", 0.5),
            Map.entry("impersonation", 0.4));
    assertThat(stalled.sources().values()).containsOnly("last-known");
    await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> nicknameAiThresholds.snapshot().sources().values().contains("redis"));
    // 이 읽기만 따로 줄였다 — RT 블랙리스트·레이트리밋이 쓰는 공용 연결은 Lettuce 기본값 그대로다.
    assertThat(sharedRedisConnectionFactory.getClientConfiguration().getCommandTimeout())
        .isEqualTo(Duration.ofSeconds(60));
  }

  @Test
  @DisplayName("판정 한 번에 Langfuse 기록 한 건이 가고, 사용자는 uid로만 싣는다")
  void recordsOneLangfuseTracePerJudgement() {
    String accessToken = signedUpSession();
    String uid = data.uidOf(userId()).toString();
    OpenAiDecisionsStub.answerProbability(0.95);

    assertThat(putProfile(accessToken, profileBody("아리스")))
        .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);

    await().atMost(Duration.ofSeconds(5)).until(() -> tracesOf(uid).size() == 1);
    LangfuseOtelStub.Received trace = tracesOf(uid).getFirst();
    assertThat(trace.authorization())
        .isEqualTo(
            "Basic "
                + Base64.getEncoder()
                    .encodeToString(
                        (LANGFUSE_PUBLIC_KEY + ":" + LANGFUSE_SECRET_KEY)
                            .getBytes(StandardCharsets.UTF_8)));
    Map<String, String> attributes = attributesOf(trace.body());
    assertThat(attributes)
        .containsEntry("langfuse.trace.name", "nickname-ai-check")
        .containsEntry("user.id", uid)
        .containsEntry("langfuse.observation.type", "generation")
        .containsEntry("langfuse.observation.model.name", "gpt-6-luna")
        .containsEntry("langfuse.observation.metadata.verdict", "rejected");
    assertThat((String) JsonPath.read(attributes.get("langfuse.observation.input"), "$.input"))
        .isEqualTo("Nickname: 아리스");
    assertThat((List<?>) JsonPath.read(attributes.get("langfuse.observation.input"), "$.questions"))
        .hasSize(3);
    // 내부 PK는 어느 칸에도 실리지 않는다.
    assertThat(attributes.values()).doesNotContain(String.valueOf(userId()));
  }

  @Test
  @DisplayName("금칙어에 걸려 AI를 부르지 않으면 Langfuse 기록도 없다")
  void noLangfuseTraceWithoutJudgement() throws InterruptedException {
    String accessToken = signedUpSession();
    String uid = data.uidOf(userId()).toString();

    assertThat(putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME)))
        .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);

    Thread.sleep(QUIET.toMillis());
    assertThat(tracesOf(uid)).isEmpty();
  }

  @Nested
  @DisplayName("판정 순서와 첫 통과 — SPEC 케이스 1~9")
  class OrderAndPass {

    @Test
    @DisplayName("[1] AI가 통과시키면 200이고 검토 행 미확인·기록 ID 행 1·Langfuse 1이며 거절 횟수 키는 없다")
    void passLeavesReviewRowTraceRowAndNoCount() {
      String accessToken = signedUpSession();
      String uid = data.uidOf(userId()).toString();
      OpenAiDecisionsStub.answerProbabilities(0.1, 0.1, 0.1);

      assertThat(putProfile(accessToken, profileBody("아리스"))).hasStatusOk();

      assertThat(data.nicknameAiReviewRow(userId())).containsEntry("status", "UNREVIEWED");
      assertThat(data.nicknameAiTraceRows(userId())).hasSize(1);
      await().atMost(Duration.ofSeconds(5)).until(() -> tracesOf(uid).size() == 1);
      assertThat(redisTemplate.hasKey(rejectsKey())).isFalse();
    }

    @Test
    @DisplayName("[2] 거절 시도 한도가 12시간 제한·목록보다 먼저다 — 429 attempts, AI 0, 횟수 그대로")
    void attemptLimitComesBeforeCooldownAndWordList() {
      String accessToken = signedUpSession();
      enterCooldown(accessToken);
      OpenAiDecisionsStub.reset();
      setRejectionCount(10);

      MvcTestResult result = putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME));

      assertThat(result).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("nickname-attempts-exceeded");
      assertThat(OpenAiDecisionsStub.received()).isEmpty();
      assertThat(rejectionCount()).isEqualTo(10L);
    }

    @Test
    @DisplayName("[3] 12시간 제한이 목록보다 먼저다 — 429 cooldown, AI 0, 횟수 그대로")
    void cooldownComesBeforeWordList() {
      String accessToken = signedUpSession();
      enterCooldown(accessToken);
      OpenAiDecisionsStub.reset();

      MvcTestResult result = putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME));

      assertThat(result).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
      assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("nickname-change-cooldown");
      assertThat(OpenAiDecisionsStub.received()).isEmpty();
      assertThat(rejectionCount()).isNull();
    }

    @Test
    @DisplayName("[4] 문자 검사가 한도보다 먼저다 — 한도에 닿아 있어도 400이고 횟수가 하나 오른다")
    void characterCheckComesBeforeAttemptLimit() {
      String accessToken = signedUpSession();
      setRejectionCount(10);

      assertThat(putProfile(accessToken, profileBody("아리스 왕자"))).hasStatus(HttpStatus.BAD_REQUEST);

      assertThat(rejectionCount()).isEqualTo(11L);
    }

    @Test
    @DisplayName("[5] 금칙어는 422이고 AI를 부르지 않으며 횟수가 하나 오른다")
    void forbiddenWordCounts() {
      String accessToken = signedUpSession();

      assertThat(putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME)))
          .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);

      assertThat(OpenAiDecisionsStub.received()).isEmpty();
      assertThat(rejectionCount()).isEqualTo(1L);
    }

    @Test
    @DisplayName("[8] 허용 낱말이 든 이름은 목록 층을 지나 AI를 한 번 부른다")
    void allowWordReachesAi() {
      String accessToken = signedUpSession();

      assertThat(putProfile(accessToken, profileBody("바보온달"))).hasStatusOk();

      assertThat(OpenAiDecisionsStub.received()).hasSize(1);
    }

    @Test
    @DisplayName("[9] 닉네임이 그대로면 한도 키를 읽지 않는다 — 읽으면 터질 키가 있어도 200이고 AI 0, 변경 횟수 그대로")
    void unchangedNicknameNeverReadsCountKey() {
      String accessToken = signedUpSession();
      String nickname = (String) data.profileRow(userId()).get("nickname");
      // 해시로 만든 키 — 횟수 읽기 스크립트가 닿으면 WRONGTYPE으로 503이 난다.
      redisTemplate.opsForHash().put(rejectsKey(), "trap", "1");

      assertThat(
              putProfile(
                  accessToken,
                  "{\"nickname\":\"%s\",\"gender\":\"FEMALE\",\"countryCode\":\"JP\"}"
                      .formatted(nickname)))
          .hasStatusOk();
      assertThat(data.profileRow(userId()).get("nickname_change_count")).isEqualTo(0);
      assertThat(OpenAiDecisionsStub.received()).isEmpty();
      // 덫이 진짜 덫인지 — 닉네임을 바꾸는 저장은 그 키를 읽다가 503이다.
      assertThat(putProfile(accessToken, profileBody("아리스")))
          .hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
    }
  }

  @Nested
  @DisplayName("AI 판정 — SPEC 케이스 10·12·13·15~18·58")
  class AiJudgement {

    @Test
    @DisplayName("[10] 정치 질문만 기준값 이상이어도 422이고 저장하지 않으며 횟수가 하나 오른다")
    void politicalOnlyRejectsAndCounts() {
      String accessToken = signedUpSession();
      OpenAiDecisionsStub.answerProbabilities(0.1, 0.9, 0.1);
      Map<String, Object> before = data.profileRow(userId());

      assertThat(putProfile(accessToken, profileBody("아리스")))
          .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);

      assertThat(data.profileRow(userId())).isEqualTo(before);
      assertThat(rejectionCount()).isEqualTo(1L);
    }

    @Test
    @DisplayName("[12] 한 질문이라도 답을 거부하면 422이고 저장하지 않는다")
    void refusalRejects() {
      String accessToken = signedUpSession();
      OpenAiDecisionsStub.answerJson(refusalBody());
      Map<String, Object> before = data.profileRow(userId());

      assertThat(putProfile(accessToken, profileBody("아리스")))
          .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);

      assertThat(data.profileRow(userId())).isEqualTo(before);
    }

    @Test
    @DisplayName("[13] AI 서버가 5xx면 503이고 다시 부르지 않으며 횟수를 올리지 않는다")
    void serverErrorIsUnavailableOnceAndNotCounted() {
      String accessToken = signedUpSession();
      OpenAiDecisionsStub.failWith(500);
      Map<String, Object> before = data.profileRow(userId());

      assertThat(putProfile(accessToken, profileBody("아리스")))
          .hasStatus(HttpStatus.SERVICE_UNAVAILABLE);

      assertThat(OpenAiDecisionsStub.received()).hasSize(1);
      assertThat(data.profileRow(userId())).isEqualTo(before);
      assertThat(rejectionCount()).isNull();
    }

    @Test
    @DisplayName("[15] 응답 헤더가 6초 뒤에 오면 5초 상한에서 끊고 503이다")
    void lateHeadersTimeOut() {
      String accessToken = signedUpSession();
      OpenAiDecisionsStub.delayHeaders(Duration.ofSeconds(6));

      long started = System.nanoTime();
      MvcTestResult result = putProfile(accessToken, profileBody("아리스"));
      Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

      assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
      assertThat(elapsed).isBetween(Duration.ofMillis(4_800), Duration.ofSeconds(6));
    }

    @Test
    @DisplayName("[16] 헤더는 곧바로 와도 본문이 6초 뒤에 오면 5초 상한에서 끊고 503이다")
    void lateBodyTimesOut() {
      String accessToken = signedUpSession();
      OpenAiDecisionsStub.delayBody(Duration.ofSeconds(6));

      long started = System.nanoTime();
      MvcTestResult result = putProfile(accessToken, profileBody("아리스"));
      Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

      assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
      assertThat(elapsed).isBetween(Duration.ofMillis(4_800), Duration.ofSeconds(6));
    }

    @Test
    @DisplayName("[17] 연결이 맺히지 않는 주소(받기 대기열이 찬 소켓)면 5초 상한에서 끊고 판정 불가(timeout)다")
    void unacceptedConnectionTimesOut() throws IOException {
      try (ServerSocket blackhole = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
        InetSocketAddress address =
            new InetSocketAddress(InetAddress.getLoopbackAddress(), blackhole.getLocalPort());
        List<Socket> fillers = new ArrayList<>();
        try {
          boolean full = fillBacklog(address, fillers);
          // 넘친 연결을 곧바로 끊는 운영체제(macOS)에서는 연결 대기를 만들 수 없어 건너뛴다 — CI(Linux)에서 돈다.
          assumeTrue(full, "받기 대기열을 채우지 못했다 — 이 환경에서는 연결 대기를 만들 수 없다");
          NicknameAiJudge judge =
              new NicknameAiJudge(
                  new NicknameAiProperties(
                      true, API_KEY, "http://127.0.0.1:" + address.getPort(), null, null),
                  nicknameAiThresholds,
                  nicknameAiTraceRecorder);

          long started = System.nanoTime();
          NicknameAiJudge.Assessment assessment = judge.assess("아리스", null, null, null);
          Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

          assertThat(assessment.outcome()).isEqualTo(NicknameAiJudge.Outcome.UNAVAILABLE);
          assertThat(assessment.cause()).isEqualTo("timeout");
          assertThat(elapsed).isBetween(Duration.ofMillis(4_800), Duration.ofSeconds(6));
        } finally {
          for (Socket filler : fillers) {
            filler.close();
          }
        }
      }
    }

    @Test
    @DisplayName("[18] 금칙어·예약어·AI 차단·답 거부의 422는 본문이 글자까지 같고 키가 정확히 다섯이다")
    void allRejectionsLookTheSame() {
      String accessToken = signedUpSession();
      String byForbidden = bodyOf(putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME)));
      String byReserved = bodyOf(putProfile(accessToken, profileBody("운영자")));
      OpenAiDecisionsStub.answerProbability(0.95);
      String byAi = bodyOf(putProfile(accessToken, profileBody("아리스")));
      OpenAiDecisionsStub.answerJson(refusalBody());
      String byRefusal = bodyOf(putProfile(accessToken, profileBody("아리스")));

      assertThat(List.of(byReserved, byAi, byRefusal)).containsOnly(byForbidden);
      Map<String, Object> keys = JsonPath.read(byForbidden, "$");
      assertThat(keys).containsOnlyKeys("type", "title", "status", "detail", "instance");
    }

    @Test
    @DisplayName("[58] AI 차단 응답에는 점수가 없고, INFO 차단 로그에 닉네임·회원 ID·점수가 남는다")
    void scoresStayInLogsOnly() {
      String accessToken = signedUpSession();
      OpenAiDecisionsStub.answerProbabilities(0.01, 0.97, 0.01);

      try (CapturedLogs logs = CapturedLogs.of(UserProfileService.class)) {
        MvcTestResult result = putProfile(accessToken, profileBody("아리스"));

        assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(bodyOf(result)).doesNotContain("0.97").doesNotContain("probability");
        assertThat(logs.infos())
            .anyMatch(
                line ->
                    line.contains("userId=" + userId())
                        && line.contains("nickname=아리스")
                        && line.contains("probability=0.97"));
      }
    }
  }

  @Nested
  @DisplayName("거절 시도 한도 — SPEC 케이스 22~34")
  class AttemptLimit {

    @Test
    @DisplayName("[22] 한도 3에서 400·422·422 뒤 다음 시도는 429이고 다시 시도할 시각은 지금 + 남은 TTL을 초로 올린 값이다")
    void reachesLimitAfterThreeRejections() {
      String accessToken = signedUpSession();
      setAttemptLimit("3", "60");

      assertThat(putProfile(accessToken, profileBody("아리스 왕자"))).hasStatus(HttpStatus.BAD_REQUEST);
      assertThat(putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME)))
          .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
      OpenAiDecisionsStub.answerProbability(0.95);
      assertThat(putProfile(accessToken, profileBody("아리스")))
          .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
      assertThat(rejectionCount()).isEqualTo(3L);
      OpenAiDecisionsStub.answerProbability(0.1);

      MvcTestResult result = putProfile(accessToken, profileBody("야옹"));
      Instant after = Instant.now();
      long remaining = ttlMillis();

      assertThat(result).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("nickname-attempts-exceeded");
      assertThat(result)
          .bodyJson()
          .extractingPath("$")
          .asMap()
          .containsOnlyKeys("type", "title", "status", "detail", "instance", "nextAttemptAt");
      String nextAttemptAt = JsonPath.read(bodyOf(result), "$.nextAttemptAt");
      assertThat(nextAttemptAt).matches("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z$");
      // 키가 사라지는 시각(지금 + 남은 TTL)을 초로 올린 값이다.
      Instant expiry = after.plusMillis(remaining);
      assertThat(Instant.parse(nextAttemptAt))
          .isBetween(expiry.minusMillis(100), expiry.plusSeconds(1).plusMillis(100));
      // AI는 422를 낸 한 번뿐이다 — 429는 AI까지 가지 않는다.
      assertThat(OpenAiDecisionsStub.received()).hasSize(1);
      assertThat(rejectionCount()).isEqualTo(3L);
    }

    @Test
    @DisplayName("[23] 12시간 제한 429·판정 불가 503·한도 429는 횟수를 올리지 않는다")
    void otherRefusalsAreNotCounted() {
      String accessToken = signedUpSession();
      OpenAiDecisionsStub.failWith(500);
      assertThat(putProfile(accessToken, profileBody("아리스")))
          .hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
      assertThat(rejectionCount()).isNull();

      OpenAiDecisionsStub.answerProbability(0.1);
      enterCooldown(accessToken);
      assertThat(putProfile(accessToken, profileBody("아리스")))
          .hasStatus(HttpStatus.TOO_MANY_REQUESTS);
      assertThat(rejectionCount()).isNull();

      setRejectionCount(10);
      assertThat(putProfile(accessToken, profileBody("아리스")))
          .hasStatus(HttpStatus.TOO_MANY_REQUESTS);
      assertThat(rejectionCount()).isEqualTo(10L);
    }

    @Test
    @DisplayName("[26] 한도에 닿아 있어도 성별·국가만 바꾸는 저장은 200이다")
    void genderOnlySaveIgnoresLimit() {
      String accessToken = signedUpSession();
      String nickname = (String) data.profileRow(userId()).get("nickname");
      setRejectionCount(10);

      assertThat(
              putProfile(
                  accessToken,
                  "{\"nickname\":\"%s\",\"gender\":\"FEMALE\",\"countryCode\":\"JP\"}"
                      .formatted(nickname)))
          .hasStatusOk();
    }

    @Test
    @DisplayName("[27] 첫 거절에 창 길이 TTL이 걸리고, 둘째 거절은 TTL을 되감지 않는다")
    void firstRejectionSetsWindowOnly() throws InterruptedException {
      String accessToken = signedUpSession();

      putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME));
      long first = ttlMillis();
      Thread.sleep(50);
      putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME));
      long second = ttlMillis();

      assertThat(first).isBetween(Duration.ofMinutes(60).minusSeconds(5).toMillis(), 3_600_000L);
      assertThat(second).isLessThan(first);
      assertThat(rejectionCount()).isEqualTo(2L);
    }

    @Test
    @DisplayName("[28] Redis가 멈추면 횟수 키를 읽지 못해 1초 안에 503이고 AI를 부르지 않는다")
    void stalledRedisBlocksWithinOneSecond() {
      String accessToken = signedUpSession();

      redisTemplate.execute(
          (RedisCallback<Object>) connection -> pause(connection, PAUSE.toMillis()));
      long started = System.nanoTime();
      MvcTestResult result = putProfile(accessToken, profileBody("아리스"));
      Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

      assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("nickname-check-unavailable");
      assertThat(elapsed).isLessThan(Duration.ofSeconds(1));
      assertThat(OpenAiDecisionsStub.received()).isEmpty();
      // 멈춤이 풀릴 때까지 기다린다 — 공용 연결은 풀릴 때까지 답을 미룬다.
      assertThat(redisTemplate.hasKey(rejectsKey())).isFalse();
    }

    @Test
    @DisplayName("[30] TTL 없는 키가 한도에 닿아 있으면 429이고 그 자리에서 창 길이 TTL이 생긴다")
    void keyWithoutTtlGetsWindow() {
      String accessToken = signedUpSession();
      redisTemplate.opsForValue().set(rejectsKey(), "10");

      assertThat(putProfile(accessToken, profileBody("아리스")))
          .hasStatus(HttpStatus.TOO_MANY_REQUESTS);

      assertThat(ttlMillis())
          .isBetween(Duration.ofMinutes(60).minusSeconds(5).toMillis(), 3_600_000L);
    }

    @Test
    @DisplayName("[31] 거절 둘 뒤 저장이 성공해도 횟수는 지우지 않는다")
    void successKeepsCount() {
      String accessToken = signedUpSession();
      putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME));
      putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME));

      assertThat(putProfile(accessToken, profileBody("아리스"))).hasStatusOk();

      assertThat(rejectionCount()).isEqualTo(2L);
    }

    @Test
    @DisplayName("[32] 같은 회원의 422 두 건이 동시에 와도 횟수는 둘 오른다")
    void concurrentRejectionsBothCount() throws Exception {
      String accessToken = signedUpSession();
      ExecutorService pool = Executors.newFixedThreadPool(2);
      try {
        CompletableFuture<Integer> first =
            CompletableFuture.supplyAsync(() -> statusOf(accessToken, FORBIDDEN_NICKNAME), pool);
        CompletableFuture<Integer> second =
            CompletableFuture.supplyAsync(() -> statusOf(accessToken, FORBIDDEN_NICKNAME), pool);

        assertThat(List.of(first.get(), second.get())).containsOnly(422);
      } finally {
        pool.shutdownNow();
      }
      assertThat(rejectionCount()).isEqualTo(2L);
    }

    @Test
    @DisplayName("[33] 어드민이 한도를 지금 횟수로 낮추면 다음 시도부터 429다")
    void loweredLimitAppliesNextAttempt() {
      String accessToken = signedUpSession();
      setRejectionCount(2);
      setAttemptLimit("2", "60");

      assertThat(putProfile(accessToken, profileBody("아리스")))
          .hasStatus(HttpStatus.TOO_MANY_REQUESTS);
    }

    @Test
    @DisplayName("[34] 창을 바꿔도 있는 키의 TTL은 그대로이고, 새로 생기는 키부터 새 창이다")
    void changedWindowAppliesToNewKeysOnly() {
      String accessToken = signedUpSession();
      putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME));
      setAttemptLimit("10", "1");

      putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME));
      assertThat(ttlMillis()).isGreaterThan(Duration.ofMinutes(59).toMillis());

      redisTemplate.delete(rejectsKey());
      putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME));
      assertThat(ttlMillis()).isBetween(1L, Duration.ofMinutes(1).toMillis());
    }
  }

  @Nested
  @DisplayName("12시간 제한 — SPEC 케이스 19와 스위치가 켜진 제한 계약")
  class NicknameChangeCooldown {

    @Test
    @DisplayName("가입 직후 프로필은 변경 0회·변경 시각 없음이다")
    void startsWithNoChange() {
      signedUpSession();

      Map<String, Object> row = data.profileRow(userId());
      assertThat(row.get("nickname_change_count")).isEqualTo(0);
      assertThat(row.get("nickname_changed_at")).isNull();
    }

    @Test
    @DisplayName("[19] 발급 이름에서 연속 세 번이면 200·200·429이고 nextChangeAt은 직전 변경 + 12시간이며 행이 움직이지 않는다")
    void rejectsThirdChangeWithinTwelveHours() {
      String accessToken = signedUpSession();
      assertThat(putProfile(accessToken, profileBody("냐옹"))).hasStatusOk();
      assertThat(putProfile(accessToken, profileBody("야옹"))).hasStatusOk();
      Map<String, Object> before = data.profileRow(userId());
      assertThat(before.get("nickname_change_count")).isEqualTo(2);
      Instant changedAt = instantOf(before.get("nickname_changed_at"));

      MvcTestResult result = putProfile(accessToken, profileBody("아리스"));

      assertThat(result).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
      assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("nickname-change-cooldown");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.nextChangeAt")
          .isEqualTo(changedAt.plus(Duration.ofHours(12)).toString());
      assertThat(result)
          .bodyJson()
          .extractingPath("$.nextChangeAt")
          .asString()
          .matches("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z$");
      assertThat(data.profileRow(userId())).isEqualTo(before);
    }

    @Test
    @DisplayName("직전 변경 뒤 12시간이 지났으면 세 번째 변경도 되고 횟수가 오른다")
    void allowsThirdChangeAfterTwelveHours() {
      String accessToken = signedUpSession();
      enterCooldown(accessToken);
      jdbcTemplate.update(
          """
          update user_profiles set nickname_changed_at = nickname_changed_at - interval '12 hours'
           where user_id = ?
          """,
          userId());

      assertThat(putProfile(accessToken, profileBody("아리스"))).hasStatusOk();

      Map<String, Object> row = data.profileRow(userId());
      assertThat(row.get("nickname")).isEqualTo("아리스");
      assertThat(row.get("nickname_change_count")).isEqualTo(3);
    }

    @Test
    @DisplayName("제한 중에도 같은 닉네임으로 성별·국가만 바꾸는 저장은 되고 세지 않는다")
    void sameNicknameSaveIsNotCounted() {
      String accessToken = signedUpSession();
      enterCooldown(accessToken);
      Map<String, Object> before = data.profileRow(userId());

      assertThat(
              putProfile(
                  accessToken,
                  "{\"nickname\":\"야옹\",\"gender\":\"FEMALE\",\"countryCode\":\"JP\"}"))
          .hasStatusOk();

      Map<String, Object> after = data.profileRow(userId());
      assertThat(after.get("gender")).isEqualTo("FEMALE");
      assertThat(after.get("nickname_change_count")).isEqualTo(before.get("nickname_change_count"));
      assertThat(after.get("nickname_changed_at")).isEqualTo(before.get("nickname_changed_at"));
    }

    @Test
    @DisplayName("금칙어에 걸린 시도는 변경으로 세지 않는다")
    void rejectedAttemptIsNotCounted() {
      String accessToken = signedUpSession();

      assertThat(putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME)))
          .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);

      assertThat(data.profileRow(userId()).get("nickname_change_count")).isEqualTo(0);
    }
  }

  @Nested
  @DisplayName("검토 행 — SPEC 케이스 39·41")
  class ReviewRow {

    @Test
    @DisplayName("[39] 정치 기준값 0.5·나머지 0.7로 통과하면 행의 세 기준값 칸은 0.700·0.500·0.700이다")
    void recordsPerQuestionThresholds() {
      String accessToken = signedUpSession();
      setThresholds("0.7", "0.5", "0.7");
      OpenAiDecisionsStub.answerProbabilities(0.1, 0.3, 0.05);

      assertThat(putProfile(accessToken, profileBody("아리스"))).hasStatusOk();

      assertThat(data.nicknameAiReviewRow(userId()))
          .containsEntry("inappropriate_threshold", new BigDecimal("0.700"))
          .containsEntry("political_threshold", new BigDecimal("0.500"))
          .containsEntry("impersonation_threshold", new BigDecimal("0.700"));
    }

    @Test
    @DisplayName("[41] 거절 시도 한도 429도 앞서 남은 행을 건드리지 않는다")
    void attemptLimitRejectionKeepsRow() {
      String accessToken = signedUpSession();
      OpenAiDecisionsStub.answerProbabilities(0.12, 0.34, 0.05);
      assertThat(putProfile(accessToken, profileBody("아리스"))).hasStatusOk();
      Map<String, Object> before = data.nicknameAiReviewRow(userId());
      setRejectionCount(10);

      assertThat(putProfile(accessToken, profileBody("야옹")))
          .hasStatus(HttpStatus.TOO_MANY_REQUESTS);

      assertThat(data.nicknameAiReviewRow(userId())).isEqualTo(before);
    }
  }

  @Nested
  @DisplayName("Langfuse 기록 ID 장부 — SPEC 케이스 44·46")
  class TraceRows {

    @Test
    @DisplayName("[44] 통과·422·503마다 장부 한 행·Langfuse 한 건이고 두 쪽의 트레이스 ID가 같다")
    void oneRowPerJudgementWithSameTraceId() {
      String accessToken = signedUpSession();
      String uid = data.uidOf(userId()).toString();
      OpenAiDecisionsStub.answerProbability(0.1);
      assertThat(putProfile(accessToken, profileBody("아리스"))).hasStatusOk();
      OpenAiDecisionsStub.answerProbability(0.95);
      assertThat(putProfile(accessToken, profileBody("야옹")))
          .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
      OpenAiDecisionsStub.failWith(500);
      assertThat(putProfile(accessToken, profileBody("나비")))
          .hasStatus(HttpStatus.SERVICE_UNAVAILABLE);

      List<Map<String, Object>> rows = data.nicknameAiTraceRows(userId());
      assertThat(rows).hasSize(3);
      await().atMost(Duration.ofSeconds(5)).until(() -> tracesOf(uid).size() == 3);
      List<String> sent =
          tracesOf(uid).stream()
              .map(trace -> (String) JsonPath.read(trace.body(), SPAN + "traceId"))
              .toList();
      assertThat(sent)
          .containsExactlyInAnyOrderElementsOf(
              rows.stream().map(row -> ((String) row.get("trace_id")).strip()).toList());
    }

    @Test
    @DisplayName("[46] 금칙어 422는 AI를 부르지 않아 장부 행도 Langfuse 기록도 없다")
    void noRowWithoutJudgement() throws InterruptedException {
      String accessToken = signedUpSession();
      String uid = data.uidOf(userId()).toString();

      assertThat(putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME)))
          .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);

      Thread.sleep(QUIET.toMillis());
      assertThat(data.nicknameAiTraceRows(userId())).isEmpty();
      assertThat(tracesOf(uid)).isEmpty();
    }
  }

  @Nested
  @DisplayName("탈퇴 회원 기록 삭제 잡 — SPEC 케이스 47~49")
  class TracePurge {

    @Test
    @DisplayName("[47] 판정 뒤 탈퇴한 회원의 기록 ID를 DELETE 본문에 싣고, 2xx면 그 행을 지우며 활성 회원 행은 남긴다")
    void deletesWithdrawnMembersTraces() {
      String accessToken = signedUpSession();
      long withdrawn = userId();
      assertThat(putProfile(accessToken, profileBody("아리스"))).hasStatusOk();
      String traceId = ((String) data.nicknameAiTraceRows(withdrawn).getFirst().get("trace_id"));
      long active = data.user("활성회원");
      data.nicknameAiTrace(traceIdOf(1), active, Instant.now());
      data.withdraw(withdrawn);
      int deletesBefore = LANGFUSE.deletes().size();

      tracePurgeJob.purgeDeletedMemberTraces();

      List<LangfuseOtelStub.Received> deletes = newDeletes(deletesBefore);
      assertThat(deletes).hasSize(1);
      List<String> sent = JsonPath.read(deletes.getFirst().body(), "$.traceIds");
      assertThat(sent).containsExactly(traceId.strip());
      assertThat(data.nicknameAiTraceRows(withdrawn)).isEmpty();
      assertThat(data.nicknameAiTraceRows(active)).hasSize(1);
    }

    @Test
    @DisplayName("[48] 탈퇴 회원 행 120개·상한 2묶음이면 DELETE 두 번(50·50)이고 20행이 남는다")
    void stopsAtMaxBatches() {
      long withdrawn = data.user("탈퇴회원");
      Instant base = Instant.parse("2026-10-22T00:00:00Z");
      for (int i = 0; i < 120; i++) {
        data.nicknameAiTrace(traceIdOf(i + 1), withdrawn, base.plusSeconds(i));
      }
      data.withdraw(withdrawn);
      int deletesBefore = LANGFUSE.deletes().size();

      new NicknameAiTracePurgeJob(
              traceRepository,
              langfuseExporter,
              transactionManager,
              new NicknameAiTracePurgeProperties(2))
          .purgeDeletedMemberTraces();

      List<LangfuseOtelStub.Received> deletes = newDeletes(deletesBefore);
      assertThat(deletes).hasSize(2);
      for (LangfuseOtelStub.Received delete : deletes) {
        assertThat((List<?>) JsonPath.read(delete.body(), "$.traceIds")).hasSize(50);
      }
      assertThat(data.nicknameAiTraceRows(withdrawn)).hasSize(20);
    }

    @Test
    @DisplayName("[49] 첫 DELETE가 429면 그 회차를 멈추고 행을 남기며 WARN을 남긴다")
    void stopsOnFailure() {
      long withdrawn = data.user("탈퇴회원");
      data.nicknameAiTrace(traceIdOf(1), withdrawn, Instant.now());
      data.withdraw(withdrawn);
      LANGFUSE.respondToDeleteWith(429);
      int deletesBefore = LANGFUSE.deletes().size();

      try (CapturedLogs logs = CapturedLogs.of(NicknameAiTracePurgeJob.class)) {
        tracePurgeJob.purgeDeletedMemberTraces();

        assertThat(logs.warnings())
            .singleElement()
            .asString()
            .contains("nickname.ai.trace.purge.failed", "cause=http-429");
      }
      assertThat(newDeletes(deletesBefore)).hasSize(1);
      assertThat(data.nicknameAiTraceRows(withdrawn)).hasSize(1);
    }

    private List<LangfuseOtelStub.Received> newDeletes(int before) {
      List<LangfuseOtelStub.Received> all = LANGFUSE.deletes();
      return all.subList(before, all.size());
    }
  }

  /** 이 계정의 기록만 — 앞 케이스의 기록이 늦게 와도 섞이지 않는다. 기록 지우기 요청은 빼고 전송만 본다. */
  private List<LangfuseOtelStub.Received> tracesOf(String uid) {
    return LANGFUSE.traces().stream()
        .filter(received -> uid.equals(attributesOf(received.body()).get("user.id")))
        .toList();
  }

  private static final String REJECTS_PREFIX = "nickname:rejects:";

  private static final String SPAN = "$.resourceSpans[0].scopeSpans[0].spans[0].";

  /** 이 계정의 거절 횟수 키 — 회원 번호로 짓는다. */
  private String rejectsKey() {
    return REJECTS_PREFIX + userId();
  }

  /** 이 계정의 거절 횟수 — 키가 없으면 {@code null}. */
  private Long rejectionCount() {
    String value = redisTemplate.opsForValue().get(rejectsKey());
    return value == null ? null : Long.valueOf(value);
  }

  /** 이 계정의 거절 횟수 키에 남은 TTL(ms). */
  private long ttlMillis() {
    Long ttl = redisTemplate.getExpire(rejectsKey(), TimeUnit.MILLISECONDS);
    return ttl == null ? -2 : ttl;
  }

  /** 이 계정의 거절 횟수를 창 60분으로 심는다. */
  private void setRejectionCount(long count) {
    redisTemplate.opsForValue().set(rejectsKey(), String.valueOf(count), Duration.ofMinutes(60));
  }

  /** 거절 시도 한도 두 칸을 적는다 — 칸 이름은 어드민 서버와 맞춘 계약 그대로다. */
  private void setAttemptLimit(String maxRejections, String windowMinutes) {
    redisTemplate
        .opsForHash()
        .putAll(
            NicknameAttemptLimitSettings.KEY,
            Map.of("maxRejections", maxRejections, "windowMinutes", windowMinutes));
  }

  private void clearRejectionCounts() {
    Set<String> keys = redisTemplate.keys(REJECTS_PREFIX + "*");
    if (keys != null && !keys.isEmpty()) {
      redisTemplate.delete(keys);
    }
  }

  /** 발급 이름에서 두 번 바꿔 12시간 제한에 들어간다 — 마지막 닉네임은 {@code 야옹}이다. */
  private void enterCooldown(String accessToken) {
    assertThat(putProfile(accessToken, profileBody("냐옹"))).hasStatusOk();
    assertThat(putProfile(accessToken, profileBody("야옹"))).hasStatusOk();
  }

  /** 정치 질문만 답을 거부한 응답 본문. */
  private static String refusalBody() {
    return ("{\"answers\":[{\"type\":\"predicate\",\"name\":\"%s\",\"probability\":0.01},"
            + "{\"type\":\"refusal\",\"name\":\"%s\"},"
            + "{\"type\":\"predicate\",\"name\":\"%s\",\"probability\":0.01}]}")
        .formatted(
            OpenAiDecisionsStub.INAPPROPRIATE_QUESTION,
            OpenAiDecisionsStub.POLITICAL_QUESTION,
            OpenAiDecisionsStub.IMPERSONATION_QUESTION);
  }

  /** 구분되는 소문자 16진 32자리 기록 ID. */
  private static String traceIdOf(int number) {
    return "%032x".formatted(number);
  }

  /**
   * 받기 대기열을 채운다 — 받지 않는 소켓에 연결을 쌓다가 연결이 제한 시간 안에 맺히지 않으면 찬 것이다.
   *
   * <p>대기열이 넘친 연결을 운영체제가 버리면(Linux 기본) 연결이 맺히지 않고 기다린다 — 이 케이스가 원하는 상태다. 넘친 연결을 곧바로 끊는 운영체제(macOS
   * 루프백은 RST로 끊는다)에서는 그 상태를 만들 수 없어 {@code false}다.
   *
   * @return 찼으면 {@code true}
   */
  private static boolean fillBacklog(InetSocketAddress address, List<Socket> fillers)
      throws IOException {
    for (int attempt = 0; attempt < 64; attempt++) {
      Socket socket = new Socket();
      try {
        socket.connect(address, 200);
        fillers.add(socket);
      } catch (SocketTimeoutException e) {
        socket.close();
        return true;
      } catch (SocketException e) {
        socket.close();
        return false;
      }
    }
    return false;
  }

  /** span 속성 목록을 이름 → 문자열 값으로 편다. */
  private static Map<String, String> attributesOf(String body) {
    List<Map<String, Object>> attributes =
        JsonPath.read(body, "$.resourceSpans[0].scopeSpans[0].spans[0].attributes");
    Map<String, String> flat = new LinkedHashMap<>();
    for (Map<String, Object> attribute : attributes) {
      @SuppressWarnings("unchecked")
      Map<String, Object> value = (Map<String, Object>) attribute.get("value");
      flat.put((String) attribute.get("key"), (String) value.get("stringValue"));
    }
    return flat;
  }

  /** 기준값 세 칸을 적는다 — 칸 이름은 어드민 서버와 맞춘 계약 그대로다. */
  private void setThresholds(String inappropriate, String political, String impersonation) {
    redisTemplate
        .opsForHash()
        .putAll(
            NicknameAiThresholds.KEY,
            Map.of(
                "inappropriate", inappropriate,
                "political", political,
                "impersonation", impersonation));
  }

  private static Object pause(RedisConnection connection, long millis) {
    return connection.execute(
        "CLIENT",
        "PAUSE".getBytes(StandardCharsets.UTF_8),
        String.valueOf(millis).getBytes(StandardCharsets.UTF_8));
  }

  private int statusOf(String accessToken, String nickname) {
    return putProfile(accessToken, profileBody(nickname)).getResponse().getStatus();
  }

  private String signedUpSession() {
    return authenticate(registeredSession()).accessToken();
  }

  private MvcTestResult putProfile(String accessToken, String body) {
    return mvc.put()
        .uri(PROFILE)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private String profileBody(String nickname) {
    return "{\"nickname\":\"%s\",\"gender\":\"MALE\",\"countryCode\":\"KR\"}".formatted(nickname);
  }

  private long userId() {
    return data.activeUserIdOf(GoogleOAuthStub.currentSub());
  }

  /** {@code timestamptz} 칸의 값 — 드라이버가 주는 타입이 설정에 따라 갈려 둘 다 받는다. */
  private static Instant instantOf(Object value) {
    if (value instanceof Timestamp timestamp) {
      return timestamp.toInstant();
    }
    if (value instanceof OffsetDateTime offsetDateTime) {
      return offsetDateTime.toInstant();
    }
    throw new IllegalArgumentException("시각 칸이 아닙니다: " + value);
  }
}
