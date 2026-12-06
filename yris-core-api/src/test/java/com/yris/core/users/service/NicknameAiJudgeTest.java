package com.yris.core.users.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.sun.net.httpserver.HttpServer;
import com.yris.core.common.observability.LangfuseExporter;
import com.yris.core.common.observability.LangfuseGeneration;
import com.yris.core.common.observability.LangfuseProperties;
import com.yris.core.testsupport.CapturedLogs;
import com.yris.core.testsupport.LangfuseOtelStub;
import com.yris.core.users.exception.NicknameCheckUnavailableException;
import com.yris.core.users.repository.NicknameAiTraceRepository;
import com.yris.core.users.service.NicknameAiJudge.QuestionVerdict;
import com.yris.core.users.service.NicknameAiThresholds.Snapshot;
import com.yris.core.users.service.NicknameAiThresholds.Source;
import com.yris.core.users.service.NicknameAiThresholds.Threshold;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.client.RestClient;

/**
 * 닉네임 AI 판정 — 요청 모양(질문 둘·입력 줄), 질문별 기준값 판정과 그 결합, 거부, 실패의 503, 꺼짐·키 없음, 로그에 키가 없는지, Langfuse 기록.
 *
 * <p>HTTP는 {@link MockRestServiceServer}가 받는다. 판정기가 쓰는 {@link RestClient} 빌더에 묶어 실제 직렬화·역직렬화를 탄다.
 * 제한 시간만은 모의 서버로 볼 수 없어(요청 팩토리를 갈아 끼운다) 로컬 HTTP 서버를 띄워 실제 기본 설정으로 잰다.
 *
 * <p>Langfuse 기록의 내용은 기록기를 mock해 넘겨받은 기록을 직접 본다. 전송 형식은 기록기 테스트 몫이다. Langfuse가 실패·지연일 때 판정이 그대로인지만
 * 진짜 기록기와 {@link LangfuseOtelStub}으로 잰다.
 */
class NicknameAiJudgeTest {

  private static final String KEY = "sk-test-secret-key-0123456789";
  private static final String BASE_URL = "https://api.openai.test";
  private static final String NICKNAME = "아리스";
  private static final UUID UID = UUID.fromString("7d0f5d8e-3c1a-4b2e-9f6a-1b2c3d4e5f60");

  /** 계정의 내부 번호 — 기록 ID 장부에만 쓰인다. */
  private static final long USER_ID = 42L;

  private static final String LANGFUSE_PUBLIC_KEY = "pk-lf-judge-test-public";
  private static final String LANGFUSE_SECRET_KEY = "sk-lf-judge-test-secret";

  private static final String INAPPROPRIATE = "inappropriate_nickname";
  private static final String POLITICAL = "political_nickname";
  private static final String IMPERSONATION = "impersonation_nickname";

  /** 영문 자판으로 친 {@code 씨발년} — 자판 읽기가 붙는 닉네임이다. */
  private static final String KEYBOARD_NICKNAME = "Tlqkfsus";

  /** 설정값 기준값 — Redis에 아무것도 없을 때의 묶음이다. 기준값을 따로 보는 케이스 밖의 기본값이다. */
  private static final Snapshot DEFAULT_THRESHOLDS = Snapshot.ofDefault(0.7);

  /** 기본 묶음의 Langfuse 메타 — 칸 이름은 해시 칸 이름이다. */
  private static final Map<String, Double> DEFAULT_THRESHOLD_VALUES =
      Map.of("inappropriate", 0.7, "political", 0.7, "impersonation", 0.7);

  private static final Map<String, String> DEFAULT_THRESHOLD_SOURCES =
      Map.of("inappropriate", "default", "political", "default", "impersonation", "default");

  /** 꺼진 Langfuse 기록기 — 기록을 따로 보는 케이스 밖의 기본값이다. */
  private static final LangfuseExporter NO_LANGFUSE =
      new LangfuseExporter(new LangfuseProperties(false, null, null, null, null), Runnable::run);

  private final RestClient.Builder builder = RestClient.builder();
  private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

  @Nested
  @DisplayName("요청")
  class Request {

    @Test
    @DisplayName("문서 원문 형태로 predicate 셋(부적절·정치·사칭)을 한 요청에 Bearer 키와 함께 보낸다")
    void sendsThreePredicatesWithBearerKey() {
      server
          .expect(requestTo(BASE_URL + "/v1/decisions"))
          .andExpect(method(HttpMethod.POST))
          .andExpect(header("Authorization", "Bearer " + KEY))
          .andExpect(content().contentType(MediaType.APPLICATION_JSON))
          .andExpect(jsonPath("$.model").value("gpt-6-luna"))
          .andExpect(jsonPath("$.input").value("Nickname: " + NICKNAME))
          .andExpect(jsonPath("$.questions.length()").value(3))
          .andExpect(jsonPath("$.questions[0].type").value("predicate"))
          .andExpect(jsonPath("$.questions[0].name").value(INAPPROPRIATE))
          .andExpect(
              jsonPath("$.questions[0].instructions")
                  .value(NicknameAiJudge.INAPPROPRIATE_INSTRUCTIONS))
          .andExpect(jsonPath("$.questions[1].type").value("predicate"))
          .andExpect(jsonPath("$.questions[1].name").value(POLITICAL))
          .andExpect(
              jsonPath("$.questions[1].instructions").value(NicknameAiJudge.POLITICAL_INSTRUCTIONS))
          .andExpect(jsonPath("$.questions[2].type").value("predicate"))
          .andExpect(jsonPath("$.questions[2].name").value(IMPERSONATION))
          .andExpect(
              jsonPath("$.questions[2].instructions")
                  .value(NicknameAiJudge.IMPERSONATION_INSTRUCTIONS))
          .andRespond(withSuccess(answers(0.1, 0.1), MediaType.APPLICATION_JSON));

      activeJudge().judge(NICKNAME, UID, USER_ID);

      server.verify();
    }

    @Test
    @DisplayName("자판 읽기가 있으면 입력에 읽기 줄을 붙인다")
    void addsKeyboardReadingLine() {
      server
          .expect(requestTo(BASE_URL + "/v1/decisions"))
          .andExpect(
              jsonPath("$.input")
                  .value("Nickname: Tlqkfsus\nRead as Korean 2-set keyboard input: 씨발년"))
          .andRespond(withSuccess(answers(0.1, 0.1), MediaType.APPLICATION_JSON));

      activeJudge().judge(KEYBOARD_NICKNAME, UID, USER_ID);

      server.verify();
    }

    @Test
    @DisplayName("섞인 닉네임은 영문 구간만 읽은 줄을 붙인다 — 한글·숫자는 그대로다")
    void readsOnlyLatinRunsOfMixedNickname() {
      server
          .expect(requestTo(BASE_URL + "/v1/decisions"))
          .andExpect(
              jsonPath("$.input")
                  .value("Nickname: 개toRl18\nRead as Korean 2-set keyboard input: 개새끼18"))
          .andRespond(withSuccess(answers(0.1, 0.1), MediaType.APPLICATION_JSON));

      activeJudge().judge("개toRl18", UID, USER_ID);

      server.verify();
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"아리스", "Scunthorpe", "Dragon7", "아리스Alice"})
    @DisplayName("읽히는 영문 구간이 없으면 닉네임 줄 하나뿐이다")
    void onlyNicknameLineWithoutReading(String nickname) {
      server
          .expect(requestTo(BASE_URL + "/v1/decisions"))
          .andExpect(jsonPath("$.input").value("Nickname: " + nickname))
          .andRespond(withSuccess(answers(0.1, 0.1), MediaType.APPLICATION_JSON));

      activeJudge().judge(nickname, UID, USER_ID);

      server.verify();
    }

    @Test
    @DisplayName("해시는 모델·입력 이름표까지 본다 — 이름표 한 줄만 바꾼 사본, 모델만 바꾼 사본은 각각 다른 값이다")
    void hashCoversModelAndLabels() {
      List<String> instructions =
          List.of(
              NicknameAiJudge.INAPPROPRIATE_INSTRUCTIONS,
              NicknameAiJudge.POLITICAL_INSTRUCTIONS,
              NicknameAiJudge.IMPERSONATION_INSTRUCTIONS);
      String same =
          NicknameAiJudge.promptHashOf(
              NicknameAiJudge.MODEL,
              NicknameAiJudge.NICKNAME_LABEL,
              NicknameAiJudge.KEYBOARD_READING_LABEL,
              instructions);
      String labelChanged =
          NicknameAiJudge.promptHashOf(
              NicknameAiJudge.MODEL,
              "Name: ",
              NicknameAiJudge.KEYBOARD_READING_LABEL,
              instructions);
      String modelChanged =
          NicknameAiJudge.promptHashOf(
              "gpt-other",
              NicknameAiJudge.NICKNAME_LABEL,
              NicknameAiJudge.KEYBOARD_READING_LABEL,
              instructions);

      assertThat(labelChanged).isNotEqualTo(same);
      assertThat(modelChanged).isNotEqualTo(same).isNotEqualTo(labelChanged);
    }
  }

  @Nested
  @DisplayName("판정")
  class Verdicts {

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(doubles = {0.7, 0.93, 1.0})
    @DisplayName("부적절 확률이 기준값 이상이면 차단이다 — 기준값과 같으면 차단, 막은 질문은 부적절")
    void rejectsWhenInappropriateAtOrAboveThreshold(double probability) {
      respond(answers(probability, 0.01));

      NicknameAiJudge.Assessment assessment = activeJudge().judge(NICKNAME, UID, USER_ID);

      assertThat(assessment.rejected()).isTrue();
      assertThat(assessment.refused()).isFalse();
      assertThat(assessment.rejectedBy()).containsExactly(INAPPROPRIATE);
      assertThat(assessment.questions())
          .containsExactly(
              new QuestionVerdict(INAPPROPRIATE, probability, false, true),
              new QuestionVerdict(POLITICAL, 0.01, false, false),
              new QuestionVerdict(IMPERSONATION, 0.01, false, false));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(doubles = {0.7, 0.93, 1.0})
    @DisplayName("정치 확률만 기준값 이상이어도 차단이다 — 막은 질문은 정치")
    void rejectsWhenPoliticalAtOrAboveThreshold(double probability) {
      respond(answers(0.02, probability));

      NicknameAiJudge.Assessment assessment = activeJudge().judge(NICKNAME, UID, USER_ID);

      assertThat(assessment.rejected()).isTrue();
      assertThat(assessment.rejectedBy()).containsExactly(POLITICAL);
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(doubles = {0.7, 0.97})
    @DisplayName("사칭 확률만 기준값 이상이어도 차단이다 — 막은 질문은 사칭")
    void rejectsWhenImpersonationAtOrAboveThreshold(double probability) {
      respond(answers(0.01, 0.0, probability));

      NicknameAiJudge.Assessment assessment = activeJudge().judge(NICKNAME, UID, USER_ID);

      assertThat(assessment.rejected()).isTrue();
      assertThat(assessment.rejectedBy()).containsExactly(IMPERSONATION);
    }

    @Test
    @DisplayName("여럿이 기준값 이상이면 막은 질문이 여럿이다 — 질문 순서로 돌려준다")
    void rejectsByMany() {
      respond(answers(0.9, 0.8, 0.1));
      respond(answers(0.9, 0.8, 0.75));

      NicknameAiJudge judge = activeJudge();

      assertThat(judge.judge(NICKNAME, UID, USER_ID).rejectedBy())
          .containsExactly(INAPPROPRIATE, POLITICAL);
      assertThat(judge.judge(NICKNAME, UID, USER_ID).rejectedBy())
          .containsExactly(INAPPROPRIATE, POLITICAL, IMPERSONATION);
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(doubles = {0.0, 0.1, 0.6999})
    @DisplayName("셋 다 기준값 미만이면 통과다")
    void passesWhenAllBelowThreshold(double probability) {
      respond(answers(probability, probability, probability));

      NicknameAiJudge.Assessment assessment = activeJudge().judge(NICKNAME, UID, USER_ID);

      assertThat(assessment.rejected()).isFalse();
      assertThat(assessment.rejectedBy()).isEmpty();
    }

    @Test
    @DisplayName("통과한 판정은 질문별 확률을 이름으로 꺼내 준다 — 저장 경로가 검토 점수로 남기는 값이다")
    void passedAssessmentGivesProbabilityByQuestion() {
      respond(answers(0.12, 0.34, 0.05));

      NicknameAiJudge.Assessment assessment = activeJudge().judge(NICKNAME, UID, USER_ID);

      assertThat(assessment.outcome()).isEqualTo(NicknameAiJudge.Outcome.PASSED);
      assertThat(assessment.probabilityOf(INAPPROPRIATE)).isEqualTo(0.12);
      assertThat(assessment.probabilityOf(POLITICAL)).isEqualTo(0.34);
      assertThat(assessment.probabilityOf(IMPERSONATION)).isEqualTo(0.05);
    }

    @Test
    @DisplayName("확률이 없는 질문(거부)의 확률을 꺼내면 값을 꾸미지 않고 터진다")
    void probabilityOfRefusedQuestionFails() {
      respond(
          """
          {"answers":[{"type":"predicate","name":"inappropriate_nickname","probability":0.05},
                      {"type":"refusal","name":"political_nickname"},
                      {"type":"predicate","name":"impersonation_nickname","probability":0.01}]}
          """);

      NicknameAiJudge.Assessment assessment = activeJudge().judge(NICKNAME, UID, USER_ID);

      assertThat(assessment.probabilityOf(INAPPROPRIATE)).isEqualTo(0.05);
      assertThatThrownBy(() -> assessment.probabilityOf(POLITICAL))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining(POLITICAL);
    }

    @Test
    @DisplayName("질문마다 자기 기준값과 견준다 — 같은 확률도 기준값이 낮은 질문만 막는다")
    void eachQuestionUsesItsOwnThreshold() {
      // 부적절 0.4 · 정치 0.6 · 사칭 0.8에서 세 확률이 모두 0.5다 — 부적절만 기준값 이상이다.
      respond(answers(0.5, 0.5, 0.5));
      // 같은 기준값에서 0.79는 사칭을 넘지 못하고, 0.6은 정치에서 기준값과 같아 막힌다.
      respond(answers(0.39, 0.6, 0.79));
      // 셋 다 자기 기준값 바로 아래면 통과다.
      respond(answers(0.399, 0.599, 0.799));

      NicknameAiJudge judge = judgeWith(thresholds(0.4, 0.6, 0.8));

      NicknameAiJudge.Assessment first = judge.judge(NICKNAME, UID, USER_ID);
      assertThat(first.rejectedBy()).containsExactly(INAPPROPRIATE);
      assertThat(first.questions())
          .containsExactly(
              new QuestionVerdict(INAPPROPRIATE, 0.5, false, true),
              new QuestionVerdict(POLITICAL, 0.5, false, false),
              new QuestionVerdict(IMPERSONATION, 0.5, false, false));
      assertThat(judge.judge(NICKNAME, UID, USER_ID).rejectedBy()).containsExactly(POLITICAL);
      assertThat(judge.judge(NICKNAME, UID, USER_ID).outcome())
          .isEqualTo(NicknameAiJudge.Outcome.PASSED);
    }

    @Test
    @DisplayName("Redis 기준값이 설정값보다 높으면 설정값 이상이어도 통과다 — 설정값은 물러설 때만 쓴다")
    void redisThresholdOverridesConfiguredValue() {
      respond(answers(0.85, 0.85, 0.85));

      NicknameAiJudge.Assessment assessment =
          judgeWith(thresholds(0.9, 0.9, 0.9)).judge(NICKNAME, UID, USER_ID);

      assertThat(assessment.outcome()).isEqualTo(NicknameAiJudge.Outcome.PASSED);
    }

    @Test
    @DisplayName("기준값은 판정 한 번에 한 번 읽고, 그 묶음을 결과에 싣는다 — 판정마다 다시 읽는다")
    void readsThresholdsOncePerCall() {
      respond(answers(0.1, 0.1));
      respond(answers(0.1, 0.1));
      AtomicInteger reads = new AtomicInteger();
      Snapshot first = thresholds(0.4, 0.6, 0.8);
      Snapshot second = thresholds(0.5, 0.5, 0.5);
      NicknameAiJudge judge =
          new NicknameAiJudge(
              new NicknameAiProperties(true, KEY, BASE_URL, null, null),
              builder(),
              () -> reads.incrementAndGet() == 1 ? first : second,
              recorder(NO_LANGFUSE));

      assertThat(judge.judge(NICKNAME, UID, USER_ID).thresholds()).isEqualTo(first);
      assertThat(reads).hasValue(1);
      assertThat(judge.assess(NICKNAME, UID, USER_ID, null).thresholds()).isEqualTo(second);
      assertThat(reads).hasValue(2);
    }

    @Test
    @DisplayName("거부는 기준값과 무관하게 차단이다 — 기준값이 1이어도 그렇다")
    void refusalRejectsRegardlessOfThreshold() {
      respond(
          """
          {"answers":[{"type":"predicate","name":"inappropriate_nickname","probability":0.05},
                      {"type":"refusal","name":"political_nickname"},
                      {"type":"predicate","name":"impersonation_nickname","probability":0.01}]}
          """);

      NicknameAiJudge.Assessment assessment =
          judgeWith(thresholds(1.0, 1.0, 1.0)).judge(NICKNAME, UID, USER_ID);

      assertThat(assessment.rejected()).isTrue();
      assertThat(assessment.rejectedBy()).containsExactly(POLITICAL);
    }

    @Test
    @DisplayName("한 질문이라도 모델이 답을 거부하면 차단이고 거부로 표시한다 — 다른 질문이 낮아도 그렇다")
    void rejectsOnRefusalOfOneQuestion() {
      respond(
          """
          {"answers":[{"type":"predicate","name":"inappropriate_nickname","probability":0.05},
                      {"type":"refusal","name":"political_nickname"},
                      {"type":"predicate","name":"impersonation_nickname","probability":0.01}]}
          """);

      NicknameAiJudge.Assessment assessment = activeJudge().judge(NICKNAME, UID, USER_ID);

      assertThat(assessment.rejected()).isTrue();
      assertThat(assessment.refused()).isTrue();
      assertThat(assessment.rejectedBy()).containsExactly(POLITICAL);
      assertThat(assessment.questions().get(1))
          .isEqualTo(new QuestionVerdict(POLITICAL, null, true, true));
      assertThat(assessment.describe())
          .isEqualTo(
              "inappropriate_nickname:probability=0.05, political_nickname:refusal,"
                  + " impersonation_nickname:probability=0.01, rejectedBy=political_nickname");
    }

    @Test
    @DisplayName("답의 순서는 판정을 바꾸지 않는다 — 결과는 질문 순서로 돌려준다")
    void answerOrderDoesNotMatter() {
      respond(
          """
          {"answers":[{"type":"predicate","name":"political_nickname","probability":0.95},
                      {"type":"predicate","name":"inappropriate_nickname","probability":0.1},
                      {"type":"predicate","name":"impersonation_nickname","probability":0.01}]}
          """);

      NicknameAiJudge.Assessment assessment = activeJudge().judge(NICKNAME, UID, USER_ID);

      assertThat(assessment.questions())
          .extracting(QuestionVerdict::question)
          .containsExactly(INAPPROPRIATE, POLITICAL, IMPERSONATION);
      assertThat(assessment.rejectedBy()).containsExactly(POLITICAL);
    }

    @Test
    @DisplayName("응답의 다른 항목과 묻지 않은 이름의 답은 읽지 않는다")
    void ignoresUnknownFieldsAndAnswers() {
      respond(
          """
          {"id":"dec_1","model":"gpt-6-luna","usage":{"input_tokens":12},
           "answers":[{"type":"predicate","name":"inappropriate_nickname","probability":0.2,"extra":1},
                      {"type":"predicate","name":"other","probability":0.99},
                      {"type":"predicate","name":"political_nickname","probability":0.1},
                      {"type":"predicate","name":"impersonation_nickname","probability":0.01}]}
          """);

      assertThat(activeJudge().judge(NICKNAME, UID, USER_ID).rejected()).isFalse();
    }
  }

  @Nested
  @DisplayName("판정 실패 — 저장을 막는 503")
  class Unavailable {

    @Test
    @DisplayName("5xx면 실패이고 WARN에 상태 코드만 남긴다")
    void failsOnServerError() {
      server.expect(requestTo(BASE_URL + "/v1/decisions")).andRespond(withServerError());

      try (CapturedLogs logs = CapturedLogs.of(NicknameAiJudge.class)) {
        NicknameAiJudge judge = activeJudge();

        assertThatThrownBy(() -> judge.judge(NICKNAME, UID, USER_ID))
            .isInstanceOf(NicknameCheckUnavailableException.class);
        assertThat(logs.warnings()).singleElement().asString().contains("http-500");
      }
    }

    @Test
    @DisplayName("4xx도 실패이고 오류 본문(키 일부가 실릴 수 있다)을 로그에 옮기지 않는다")
    void failsOnClientErrorWithoutLoggingBody() {
      server
          .expect(requestTo(BASE_URL + "/v1/decisions"))
          .andRespond(
              withStatus(HttpStatus.UNAUTHORIZED)
                  .contentType(MediaType.APPLICATION_JSON)
                  .body("{\"error\":{\"message\":\"Incorrect API key provided: " + KEY + "\"}}"));

      try (CapturedLogs logs = CapturedLogs.of(NicknameAiJudge.class)) {
        NicknameAiJudge judge = activeJudge();

        assertThatThrownBy(() -> judge.judge(NICKNAME, UID, USER_ID))
            .isInstanceOf(NicknameCheckUnavailableException.class);
        assertThat(logs.warnings()).singleElement().asString().contains("http-401");
        assertThat(allMessages(logs)).noneMatch(message -> message.contains(KEY));
      }
    }

    @Test
    @DisplayName("네트워크 오류면 실패다")
    void failsOnNetworkError() {
      server
          .expect(requestTo(BASE_URL + "/v1/decisions"))
          .andRespond(withException(new IOException("connection reset")));

      try (CapturedLogs logs = CapturedLogs.of(NicknameAiJudge.class)) {
        NicknameAiJudge judge = activeJudge();

        assertThatThrownBy(() -> judge.judge(NICKNAME, UID, USER_ID))
            .isInstanceOf(NicknameCheckUnavailableException.class);
        assertThat(logs.warnings()).singleElement().asString().contains("cause=network");
      }
    }

    @Test
    @DisplayName("소켓 시간 초과는 시간 초과로 분류한다")
    void classifiesSocketTimeout() {
      server
          .expect(requestTo(BASE_URL + "/v1/decisions"))
          .andRespond(withException(new SocketTimeoutException("read timed out")));

      try (CapturedLogs logs = CapturedLogs.of(NicknameAiJudge.class)) {
        NicknameAiJudge judge = activeJudge();

        assertThatThrownBy(() -> judge.judge(NICKNAME, UID, USER_ID))
            .isInstanceOf(NicknameCheckUnavailableException.class);
        assertThat(logs.warnings()).singleElement().asString().contains("cause=timeout");
      }
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(
        strings = {
          "{}",
          "{\"answers\":null}",
          "{\"answers\":[]}",
          "{\"answers\":[{\"type\":\"predicate\",\"name\":\"other\",\"probability\":0.1}]}",
          // 한 질문의 답이 빠졌다 — 다른 답이 무엇이든(차단을 말해도) 판정 불가다.
          "{\"answers\":[{\"type\":\"predicate\",\"name\":\"inappropriate_nickname\",\"probability\":0.1}]}",
          "{\"answers\":[{\"type\":\"predicate\",\"name\":\"political_nickname\",\"probability\":0.1}]}",
          "{\"answers\":[{\"type\":\"predicate\",\"name\":\"inappropriate_nickname\",\"probability\":0.1},"
              + "{\"type\":\"predicate\",\"name\":\"political_nickname\",\"probability\":0.1}]}",
          "{\"answers\":[{\"type\":\"predicate\",\"name\":\"inappropriate_nickname\",\"probability\":0.99},"
              + "{\"type\":\"predicate\",\"name\":\"political_nickname\",\"probability\":0.99}]}",
          "{\"answers\":[{\"type\":\"predicate\",\"name\":\"inappropriate_nickname\",\"probability\":0.1},"
              + "{\"type\":\"predicate\",\"name\":\"impersonation_nickname\",\"probability\":0.99}]}",
          "{\"answers\":[{\"type\":\"refusal\",\"name\":\"political_nickname\"}]}",
          // 한 질문의 답이 둘이다.
          "{\"answers\":[{\"type\":\"predicate\",\"name\":\"inappropriate_nickname\",\"probability\":0.1},"
              + "{\"type\":\"predicate\",\"name\":\"inappropriate_nickname\",\"probability\":0.9},"
              + "{\"type\":\"predicate\",\"name\":\"political_nickname\",\"probability\":0.1},"
              + "{\"type\":\"predicate\",\"name\":\"impersonation_nickname\",\"probability\":0.1}]}",
          // 한 질문의 답 형식이 어긋났다 — 확률 없음·범위 밖·모르는 type·문자열 확률.
          "{\"answers\":[{\"type\":\"predicate\",\"name\":\"inappropriate_nickname\"},"
              + "{\"type\":\"predicate\",\"name\":\"political_nickname\",\"probability\":0.1},"
              + "{\"type\":\"predicate\",\"name\":\"impersonation_nickname\",\"probability\":0.1}]}",
          "{\"answers\":[{\"type\":\"predicate\",\"name\":\"inappropriate_nickname\",\"probability\":1.5},"
              + "{\"type\":\"predicate\",\"name\":\"political_nickname\",\"probability\":0.1},"
              + "{\"type\":\"predicate\",\"name\":\"impersonation_nickname\",\"probability\":0.1}]}",
          "{\"answers\":[{\"type\":\"predicate\",\"name\":\"inappropriate_nickname\",\"probability\":0.1},"
              + "{\"type\":\"predicate\",\"name\":\"political_nickname\",\"probability\":-0.1},"
              + "{\"type\":\"predicate\",\"name\":\"impersonation_nickname\",\"probability\":0.1}]}",
          "{\"answers\":[{\"type\":\"score\",\"name\":\"inappropriate_nickname\",\"probability\":0.1},"
              + "{\"type\":\"predicate\",\"name\":\"political_nickname\",\"probability\":0.1},"
              + "{\"type\":\"predicate\",\"name\":\"impersonation_nickname\",\"probability\":0.1}]}",
          "{\"answers\":[{\"type\":\"predicate\",\"name\":\"inappropriate_nickname\",\"probability\":0.1},"
              + "{\"type\":\"predicate\",\"name\":\"political_nickname\",\"probability\":0.1},"
              + "{\"type\":\"predicate\",\"name\":\"impersonation_nickname\",\"probability\":\"high\"}]}",
          // 한 질문은 거부(차단)지만 다른 질문의 형식이 어긋났다 — 반쪽 응답은 믿지 않는다.
          "{\"answers\":[{\"type\":\"refusal\",\"name\":\"inappropriate_nickname\"},"
              + "{\"type\":\"predicate\",\"name\":\"political_nickname\",\"probability\":2},"
              + "{\"type\":\"predicate\",\"name\":\"impersonation_nickname\",\"probability\":0.1}]}",
          "not json"
        })
    @DisplayName("응답 형식이 어긋나면 실패다 — answers 없음·한 답 누락·겹침·확률 없음·범위 밖·모르는 type·JSON 아님")
    void failsOnMalformedResponse(String body) {
      respond(body);

      NicknameAiJudge judge = activeJudge();

      assertThatThrownBy(() -> judge.judge(NICKNAME, UID, USER_ID))
          .isInstanceOf(NicknameCheckUnavailableException.class);
    }

    @Test
    @DisplayName("한 질문의 답이 빠지면 원인 종류는 이름 불일치다")
    void missingAnswerIsNameMismatch() {
      respond(
          """
          {"answers":[{"type":"predicate","name":"inappropriate_nickname","probability":0.99}]}
          """);

      NicknameAiJudge.Assessment assessment = activeJudge().assess(NICKNAME, UID, USER_ID, null);

      assertThat(assessment.outcome()).isEqualTo(NicknameAiJudge.Outcome.UNAVAILABLE);
      assertThat(assessment.cause()).isEqualTo("malformed:name-mismatch");
      assertThat(assessment.questions()).isEmpty();
    }

    @Test
    @DisplayName("본문이 JSON이 아니면 실패다")
    void failsOnNonJsonBody() {
      server
          .expect(requestTo(BASE_URL + "/v1/decisions"))
          .andRespond(withSuccess("<html>gateway</html>", MediaType.TEXT_HTML));

      NicknameAiJudge judge = activeJudge();

      assertThatThrownBy(() -> judge.judge(NICKNAME, UID, USER_ID))
          .isInstanceOf(NicknameCheckUnavailableException.class);
    }

    @Test
    @DisplayName("기본 설정으로 5초 안에 응답이 없으면 그 즈음 끊고 실패다")
    void timesOutAfterFiveSeconds() throws Exception {
      // 모의 서버는 요청 팩토리를 갈아 끼워 제한 시간을 타지 않는다 — 실제 소켓으로 잰다.
      CountDownLatch release = new CountDownLatch(1);
      AtomicInteger received = new AtomicInteger();
      ExecutorService handlers = Executors.newCachedThreadPool();
      HttpServer slow =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      slow.createContext(
          "/v1/decisions",
          exchange -> {
            received.incrementAndGet();
            try {
              release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
            exchange.close();
          });
      slow.setExecutor(handlers);
      slow.start();
      try (CapturedLogs logs = CapturedLogs.of(NicknameAiJudge.class)) {
        NicknameAiJudge judge =
            new NicknameAiJudge(
                new NicknameAiProperties(
                    true, KEY, "http://127.0.0.1:" + slow.getAddress().getPort(), null, null),
                thresholdsComponent(Snapshot.ofDefault(0.7)),
                recorder(NO_LANGFUSE));

        long started = System.nanoTime();
        assertThatThrownBy(() -> judge.judge(NICKNAME, UID, USER_ID))
            .isInstanceOf(NicknameCheckUnavailableException.class);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertThat(received).hasValue(1);
        assertThat(elapsed).isBetween(Duration.ofMillis(4_800), Duration.ofMillis(6_000));
        assertThat(logs.warnings()).singleElement().asString().contains("cause=timeout");
      } finally {
        release.countDown();
        slow.stop(0);
        handlers.shutdownNow();
      }
    }

    @Test
    @DisplayName("헤더는 곧바로 와도 본문이 제한 시간을 넘기면 끊고 원인은 timeout이다 — 제한 시간은 판정 한 번 전체다")
    void bodyCountsTowardTimeout() throws Exception {
      CountDownLatch release = new CountDownLatch(1);
      ExecutorService handlers = Executors.newCachedThreadPool();
      HttpServer slowBody =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      slowBody.createContext(
          "/v1/decisions",
          exchange -> {
            byte[] body = answers(0.1, 0.1).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            try (var out = exchange.getResponseBody()) {
              exchange.sendResponseHeaders(200, body.length);
              out.write(body, 0, 1);
              out.flush();
              release.await(10, TimeUnit.SECONDS);
              out.write(body, 1, body.length - 1);
            } catch (IOException | InterruptedException e) {
              // 판정기가 제한 시간으로 끊었다.
            }
          });
      slowBody.setExecutor(handlers);
      slowBody.start();
      try (CapturedLogs logs = CapturedLogs.of(NicknameAiJudge.class)) {
        NicknameAiJudge judge =
            new NicknameAiJudge(
                new NicknameAiProperties(
                    true,
                    KEY,
                    "http://127.0.0.1:" + slowBody.getAddress().getPort(),
                    null,
                    Duration.ofSeconds(1)),
                thresholdsComponent(Snapshot.ofDefault(0.7)),
                recorder(NO_LANGFUSE));

        long started = System.nanoTime();
        assertThatThrownBy(() -> judge.judge(NICKNAME, UID, USER_ID))
            .isInstanceOf(NicknameCheckUnavailableException.class);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertThat(elapsed).isBetween(Duration.ofMillis(900), Duration.ofMillis(2_000));
        assertThat(logs.warnings()).singleElement().asString().contains("cause=timeout");
      } finally {
        release.countDown();
        slowBody.stop(0);
        handlers.shutdownNow();
      }
    }
  }

  @Nested
  @DisplayName("꺼짐·키 없음")
  class Inactive {

    @Test
    @DisplayName("꺼져 있으면 클라이언트를 만들지 않고 호출 없이 통과한다")
    void disabledNeverCalls() {
      try (CapturedLogs logs = CapturedLogs.of(NicknameAiJudge.class)) {
        NicknameAiJudge judge =
            new NicknameAiJudge(
                new NicknameAiProperties(false, KEY, BASE_URL, null, null),
                never(),
                neverThresholds(),
                recorder(NO_LANGFUSE));

        assertThat(judge.active()).isFalse();
        // 통과로 다루되 판정한 적이 없다는 것이 결과에 드러나야 저장 경로가 옛 검토 점수를 지운다.
        assertThat(judge.judge(NICKNAME, UID, USER_ID).outcome())
            .isEqualTo(NicknameAiJudge.Outcome.DISABLED);
        assertThat(judge.judge(NICKNAME, UID, USER_ID).rejected()).isFalse();
        // 운영 기본값이 꺼짐이라 매 기동마다 경고가 찍히면 소음이다.
        assertThat(logs.warnings()).isEmpty();
      }
      server.verify();
    }

    @ParameterizedTest(name = "[{index}] \"{0}\"")
    @ValueSource(strings = {"", "   "})
    @DisplayName("켰는데 키가 비면(공백뿐이어도) 설정을 만들 때 깨진다 — 서버가 뜨지 않아 배포가 롤백된다")
    void enabledWithoutKeyFailsStartup(String key) {
      assertThatThrownBy(() -> new NicknameAiProperties(true, key, BASE_URL, null, null))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("OPENAI_API_KEY");
    }

    @Test
    @DisplayName("꺼져 있으면 키가 비어도 설정을 만든다 — 로컬·테스트는 키 없이 뜬다")
    void disabledWithoutKeyStarts() {
      assertThat(new NicknameAiProperties(false, "", BASE_URL, null, null).enabled()).isFalse();
    }

    @Test
    @DisplayName("키가 없는 것과 꺼진 것은 같은 빈 설정에서 출발한다")
    void emptyPropertiesAreDisabledWithDefaults() {
      NicknameAiProperties properties = NicknameAiProperties.disabled();

      assertThat(properties.enabled()).isFalse();
      assertThat(properties.hasApiKey()).isFalse();
      assertThat(properties.baseUrl()).isEqualTo("https://api.openai.com");
      assertThat(properties.timeout()).isEqualTo(Duration.ofSeconds(5));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(doubles = {-0.01, 1.01})
    @DisplayName("기준값이 0~1 밖이면 기동에서 깨진다")
    void rejectsThresholdOutOfRange(double threshold) {
      assertThatThrownBy(() -> new NicknameAiProperties(true, KEY, BASE_URL, threshold, null))
          .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(doubles = {0.705, 0.001, 0.7005})
    @DisplayName("기준값이 소수 둘째 자리보다 잘면 기동에서 깨진다 — Redis 칸과 같은 규칙이다")
    void rejectsThresholdFinerThanTwoDecimals(double threshold) {
      assertThatThrownBy(() -> new NicknameAiProperties(true, KEY, BASE_URL, threshold, null))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("소수 2째 자리");
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(doubles = {0.0, 0.65, 0.7, 1.0})
    @DisplayName("소수 둘째 자리까지인 기준값은 받는다")
    void acceptsThresholdWithinTable(double threshold) {
      assertThat(new NicknameAiProperties(true, KEY, BASE_URL, threshold, null).threshold())
          .isEqualTo(threshold);
    }
  }

  @Nested
  @DisplayName("Langfuse 기록")
  class LangfuseRecord {

    private final LangfuseExporter langfuse = mock(LangfuseExporter.class);

    @Test
    @DisplayName("판정 한 번에 기록 한 건 — 이름·uid·모델·입력(질문 셋)·질문별 답·판정·막은 질문·토큰·설정값을 싣는다")
    void recordsOneGenerationPerCall() throws Exception {
      respond(
          """
          {"answers":[{"type":"predicate","name":"inappropriate_nickname","probability":0.93},
                      {"type":"predicate","name":"political_nickname","probability":0.01},
                      {"type":"predicate","name":"impersonation_nickname","probability":0.01}],
           "usage":{"input_tokens":120,"output_tokens":3,"total_tokens":123}}
          """);

      activeJudge(langfuse).judge(NICKNAME, UID, USER_ID);

      LangfuseGeneration generation = recorded();
      assertThat(generation.traceName()).isEqualTo("nickname-ai-check");
      assertThat(generation.name()).isEqualTo("nickname-ai:judge");
      assertThat(generation.userId()).isEqualTo(UID.toString());
      assertThat(generation.model()).isEqualTo("gpt-6-luna");
      assertThat(generation.input())
          .isEqualTo(
              Map.of(
                  "input",
                  "Nickname: " + NICKNAME,
                  "questions",
                  List.of(
                      Map.of(
                          "type",
                          "predicate",
                          "name",
                          INAPPROPRIATE,
                          "instructions",
                          NicknameAiJudge.INAPPROPRIATE_INSTRUCTIONS),
                      Map.of(
                          "type",
                          "predicate",
                          "name",
                          POLITICAL,
                          "instructions",
                          NicknameAiJudge.POLITICAL_INSTRUCTIONS),
                      Map.of(
                          "type",
                          "predicate",
                          "name",
                          IMPERSONATION,
                          "instructions",
                          NicknameAiJudge.IMPERSONATION_INSTRUCTIONS))));
      assertThat(generation.output())
          .isEqualTo(
              Map.of(
                  "answers",
                  List.of(
                      Map.of("type", "predicate", "name", INAPPROPRIATE, "probability", 0.93),
                      Map.of("type", "predicate", "name", POLITICAL, "probability", 0.01),
                      Map.of("type", "predicate", "name", IMPERSONATION, "probability", 0.01)),
                  "verdict",
                  "rejected",
                  "rejectedBy",
                  List.of(INAPPROPRIATE)));
      assertThat(generation.usage()).isEqualTo(new LangfuseGeneration.Usage(120L, 3L, 123L));
      assertThat(generation.level()).isEqualTo(LangfuseGeneration.Level.DEFAULT);
      assertThat(generation.statusMessage()).isNull();
      assertThat(generation.start()).isBeforeOrEqualTo(generation.end());
      assertThat(generation.metadata())
          .isEqualTo(
              Map.of(
                  "verdict",
                  "rejected",
                  "rejectedBy",
                  INAPPROPRIATE,
                  "thresholds",
                  DEFAULT_THRESHOLD_VALUES,
                  "thresholdSources",
                  DEFAULT_THRESHOLD_SOURCES,
                  "timeoutMs",
                  5000L,
                  "promptHash",
                  promptHash()));
    }

    @Test
    @DisplayName("메타에 그 판정이 쓴 질문별 기준값과 출처를 싣는다 — 판정 불가여도 싣는다")
    void recordsThresholdsAndSources() {
      server.expect(requestTo(BASE_URL + "/v1/decisions")).andRespond(withServerError());
      Snapshot mixed =
          new Snapshot(
              new Threshold(0.65, Source.REDIS),
              new Threshold(0.5, Source.LAST_KNOWN),
              new Threshold(0.7, Source.DEFAULT));

      judgeWith(mixed, langfuse).assess(NICKNAME, UID, USER_ID, null);

      Map<String, ?> metadata = recorded().metadata();
      assertThat(metadata.get("thresholds"))
          .isEqualTo(Map.of("inappropriate", 0.65, "political", 0.5, "impersonation", 0.7));
      assertThat(metadata.get("thresholdSources"))
          .isEqualTo(
              Map.of(
                  "inappropriate", "redis", "political", "last-known", "impersonation", "default"));
      assertThat(metadata).doesNotContainKey("threshold");
    }

    @Test
    @DisplayName("세 판정 기준 본문을 입력에 그대로 싣고, 묶어 보기용 해시는 모델·이름표 둘·세 본문을 NUL로 이은 SHA-256이다")
    void instructionsTravelInFullWithHash() throws Exception {
      respond(answers(0.1, 0.1));

      activeJudge(langfuse).judge(NICKNAME, UID, USER_ID);

      LangfuseGeneration generation = recorded();
      assertThat(String.valueOf(generation.input()))
          .contains(NicknameAiJudge.INAPPROPRIATE_INSTRUCTIONS)
          .contains(NicknameAiJudge.POLITICAL_INSTRUCTIONS)
          .contains(NicknameAiJudge.IMPERSONATION_INSTRUCTIONS);
      assertThat(generation.metadata().get("promptHash"))
          .asString()
          .matches("[0-9a-f]{64}")
          .isEqualTo(promptHash())
          .isEqualTo(NicknameAiJudge.PROMPT_HASH)
          .isNotEqualTo(sha256(NicknameAiJudge.INAPPROPRIATE_INSTRUCTIONS));
    }

    @Test
    @DisplayName("자판 읽기가 있으면 입력의 input 칸에 읽기 줄까지 그대로 싣는다")
    void recordsKeyboardReadingLine() {
      respond(answers(0.99, 0.01));

      activeJudge(langfuse).judge(KEYBOARD_NICKNAME, UID, USER_ID);

      @SuppressWarnings("unchecked")
      Map<String, Object> input = (Map<String, Object>) recorded().input();
      assertThat(input.get("input"))
          .isEqualTo("Nickname: Tlqkfsus\nRead as Korean 2-set keyboard input: 씨발년");
    }

    @Test
    @DisplayName("통과는 passed이고 막은 질문 칸이 없다 — 합계가 없으면 입력·출력을 더한다")
    void passedWithDerivedTotal() {
      respond(
          """
          {"answers":[{"type":"predicate","name":"inappropriate_nickname","probability":0.1},
                      {"type":"predicate","name":"political_nickname","probability":0.2},
                      {"type":"predicate","name":"impersonation_nickname","probability":0.01}],
           "usage":{"input_tokens":10,"output_tokens":2}}
          """);

      activeJudge(langfuse).judge(NICKNAME, UID, USER_ID);

      LangfuseGeneration generation = recorded();
      assertThat(generation.metadata().get("verdict")).isEqualTo("passed");
      assertThat(generation.metadata()).doesNotContainKey("rejectedBy");
      assertThat(((Map<?, ?>) generation.output()).containsKey("rejectedBy")).isFalse();
      assertThat(generation.usage()).isEqualTo(new LangfuseGeneration.Usage(10L, 2L, 12L));
    }

    @Test
    @DisplayName("정치 질문이 막으면 막은 질문 칸이 정치다")
    void politicalRejectionIsTagged() {
      respond(answers(0.02, 0.97));

      activeJudge(langfuse).judge(NICKNAME, UID, USER_ID);

      LangfuseGeneration generation = recorded();
      assertThat(generation.metadata().get("rejectedBy")).isEqualTo(POLITICAL);
      assertThat(((Map<?, ?>) generation.output()).get("rejectedBy")).isEqualTo(List.of(POLITICAL));
    }

    @Test
    @DisplayName("사칭 질문이 막으면 막은 질문 칸이 사칭이고, 여럿이면 쉼표로 잇는다")
    void impersonationRejectionIsTagged() {
      respond(answers(0.75, 0.0, 0.97));

      activeJudge(langfuse).judge(NICKNAME, UID, USER_ID);

      LangfuseGeneration generation = recorded();
      assertThat(generation.metadata().get("rejectedBy"))
          .isEqualTo("inappropriate_nickname,impersonation_nickname");
      assertThat(((Map<?, ?>) generation.output()).get("rejectedBy"))
          .isEqualTo(List.of(INAPPROPRIATE, IMPERSONATION));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(
        strings = {
          "",
          ",\"usage\":null",
          ",\"usage\":5",
          ",\"usage\":{\"input_tokens\":\"many\",\"output_tokens\":1.5}"
        })
    @DisplayName("usage가 없거나 모양이 달라도 판정은 그대로이고 토큰 칸만 빈다")
    void oddUsageNeverBreaksJudgement(String usage) {
      respond(answers(0.93, 0.01).strip().replaceFirst("}$", usage + "}"));

      NicknameAiJudge.Assessment assessment = activeJudge(langfuse).judge(NICKNAME, UID, USER_ID);

      assertThat(assessment.rejected()).isTrue();
      assertThat(recorded().usage()).isNull();
    }

    @Test
    @DisplayName("거부는 차단이고 수준을 WARNING으로 올린다")
    void refusalIsWarning() {
      respond(
          """
          {"answers":[{"type":"predicate","name":"inappropriate_nickname","probability":0.1},
                      {"type":"refusal","name":"political_nickname"},
                      {"type":"predicate","name":"impersonation_nickname","probability":0.01}]}
          """);

      activeJudge(langfuse).judge(NICKNAME, UID, USER_ID);

      LangfuseGeneration generation = recorded();
      assertThat(generation.output())
          .isEqualTo(
              Map.of(
                  "answers",
                  List.of(
                      Map.of("type", "predicate", "name", INAPPROPRIATE, "probability", 0.1),
                      Map.of("type", "refusal", "name", POLITICAL),
                      Map.of("type", "predicate", "name", IMPERSONATION, "probability", 0.01)),
                  "verdict",
                  "rejected",
                  "rejectedBy",
                  List.of(POLITICAL)));
      assertThat(generation.level()).isEqualTo(LangfuseGeneration.Level.WARNING);
      assertThat(generation.statusMessage()).isEqualTo("refusal");
    }

    @Test
    @DisplayName("판정을 못 받아도 기록 한 건 — 수준 ERROR와 원인 종류를 싣고 답·토큰은 비운다")
    void failureIsRecordedAsError() {
      server.expect(requestTo(BASE_URL + "/v1/decisions")).andRespond(withServerError());
      NicknameAiJudge judge = activeJudge(langfuse);

      assertThatThrownBy(() -> judge.judge(NICKNAME, UID, USER_ID))
          .isInstanceOf(NicknameCheckUnavailableException.class);

      LangfuseGeneration generation = recorded();
      assertThat(generation.output())
          .isEqualTo(Map.of("verdict", "unavailable", "cause", "http-500"));
      assertThat(generation.level()).isEqualTo(LangfuseGeneration.Level.ERROR);
      assertThat(generation.statusMessage()).isEqualTo("http-500");
      assertThat(generation.metadata().get("verdict")).isEqualTo("unavailable");
      assertThat(generation.metadata().get("cause")).isEqualTo("http-500");
      assertThat(generation.metadata()).doesNotContainKey("rejectedBy");
      assertThat(generation.usage()).isNull();
    }

    @Test
    @DisplayName("응답 형식이 어긋난 실패는 받은 답을 그대로 함께 싣는다")
    void malformedFailureKeepsReceivedAnswers() {
      respond(
          """
          {"answers":[{"type":"predicate","name":"inappropriate_nickname","probability":1.5},
                      {"type":"predicate","name":"political_nickname","probability":0.1},
                      {"type":"predicate","name":"impersonation_nickname","probability":0.01}],
           "usage":{"input_tokens":120,"output_tokens":3}}
          """);
      NicknameAiJudge judge = activeJudge(langfuse);

      assertThatThrownBy(() -> judge.judge(NICKNAME, UID, USER_ID))
          .isInstanceOf(NicknameCheckUnavailableException.class);

      LangfuseGeneration generation = recorded();
      assertThat(generation.output())
          .isEqualTo(
              Map.of(
                  "answers",
                  List.of(
                      Map.of("type", "predicate", "name", INAPPROPRIATE, "probability", 1.5),
                      Map.of("type", "predicate", "name", POLITICAL, "probability", 0.1),
                      Map.of("type", "predicate", "name", IMPERSONATION, "probability", 0.01)),
                  "verdict",
                  "unavailable",
                  "cause",
                  "malformed:probability-out-of-range"));
      assertThat(generation.usage()).isEqualTo(new LangfuseGeneration.Usage(120L, 3L, 123L));
    }

    @Test
    @DisplayName("한 답이 빠진 실패도 받은 답 하나를 싣는다 — 무엇이 빠졌는지가 기록에서 보인다")
    void missingAnswerFailureShowsWhatCame() {
      respond(
          """
          {"answers":[{"type":"predicate","name":"inappropriate_nickname","probability":0.2}]}
          """);
      NicknameAiJudge judge = activeJudge(langfuse);

      assertThatThrownBy(() -> judge.judge(NICKNAME, UID, USER_ID))
          .isInstanceOf(NicknameCheckUnavailableException.class);

      assertThat(recorded().output())
          .isEqualTo(
              Map.of(
                  "answers",
                  List.of(Map.of("type", "predicate", "name", INAPPROPRIATE, "probability", 0.2)),
                  "verdict",
                  "unavailable",
                  "cause",
                  "malformed:name-mismatch"));
    }

    @Test
    @DisplayName("판정기가 꺼져 있으면 기록하지 않는다")
    void disabledJudgeNeverRecords() {
      NicknameAiJudge judge =
          new NicknameAiJudge(
              new NicknameAiProperties(false, KEY, BASE_URL, null, null),
              never(),
              neverThresholds(),
              recorder(langfuse));

      judge.judge(NICKNAME, UID, USER_ID);

      verifyNoInteractions(langfuse);
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @EnumSource(LangfuseTrouble.class)
    @DisplayName("Langfuse가 5xx·멈춤·연결 실패여도 판정 결과와 걸린 시간이 같고 로그에 키가 없다")
    void langfuseTroubleNeverReachesJudgement(LangfuseTrouble trouble) throws Exception {
      respond(answers(0.93, 0.01));
      ExecutorService exportThread = Executors.newSingleThreadExecutor();
      try (LangfuseOtelStub stub = LangfuseOtelStub.start();
          CapturedLogs judgeLogs = CapturedLogs.of(NicknameAiJudge.class);
          CapturedLogs exportLogs = CapturedLogs.of(LangfuseExporter.class)) {
        String baseUrl = trouble.prepare(stub);
        LangfuseExporter exporter =
            new LangfuseExporter(
                new LangfuseProperties(
                    true, baseUrl, LANGFUSE_PUBLIC_KEY, LANGFUSE_SECRET_KEY, Duration.ofSeconds(2)),
                exportThread);

        long started = System.nanoTime();
        NicknameAiJudge.Assessment assessment = activeJudge(exporter).judge(NICKNAME, UID, USER_ID);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertThat(assessment.outcome()).isEqualTo(NicknameAiJudge.Outcome.REJECTED);
        assertThat(assessment.questions())
            .containsExactly(
                new QuestionVerdict(INAPPROPRIATE, 0.93, false, true),
                new QuestionVerdict(POLITICAL, 0.01, false, false),
                new QuestionVerdict(IMPERSONATION, 0.01, false, false));
        // Langfuse를 기다렸다면 멈춤은 2초(전송 제한 시간)를 물었을 것이다.
        assertThat(elapsed).isLessThan(Duration.ofMillis(500));
        assertThat(judgeLogs.warnings()).isEmpty();
        // 정말로 보내러 갔는지 — 실패 WARN(또는 멈춘 요청의 도착)을 기다린다. 안 보냈다면 위 단언은 아무것도 재지 않은 것이다.
        await()
            .atMost(Duration.ofSeconds(5))
            .until(() -> trouble.attempted(stub, exportLogs.warnings()));
        for (List<String> messages : List.of(allMessages(judgeLogs), allMessages(exportLogs))) {
          assertThat(messages)
              .noneMatch(message -> message.contains(KEY))
              .noneMatch(message -> message.contains(LANGFUSE_SECRET_KEY))
              .noneMatch(message -> message.contains(LANGFUSE_PUBLIC_KEY));
        }
      } finally {
        exportThread.shutdownNow();
      }
    }

    /** 넘겨받은 기록 한 건을 꺼내 조립한다 — 정확히 한 번 넘겼어야 한다. */
    @SuppressWarnings("unchecked")
    private LangfuseGeneration recorded() {
      ArgumentCaptor<Supplier<LangfuseGeneration>> captor = ArgumentCaptor.forClass(Supplier.class);
      verify(langfuse, times(1)).export(anyString(), captor.capture());
      return captor.getValue().get();
    }
  }

  /** Langfuse 쪽 장애 셋 — 판정은 셋 모두에서 같아야 한다. */
  enum LangfuseTrouble {
    SERVER_ERROR {
      @Override
      String prepare(LangfuseOtelStub stub) {
        stub.respondWith(503);
        return stub.baseUrl();
      }

      @Override
      boolean attempted(LangfuseOtelStub stub, List<String> warnings) {
        return warnings.stream().anyMatch(warning -> warning.contains("cause=http-503"));
      }
    },
    STALLED {
      @Override
      String prepare(LangfuseOtelStub stub) {
        stub.hold();
        return stub.baseUrl();
      }

      @Override
      boolean attempted(LangfuseOtelStub stub, List<String> warnings) {
        return stub.received().size() == 1;
      }
    },
    UNREACHABLE {
      @Override
      String prepare(LangfuseOtelStub stub) throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
          return "http://127.0.0.1:" + socket.getLocalPort();
        }
      }

      @Override
      boolean attempted(LangfuseOtelStub stub, List<String> warnings) {
        return warnings.stream().anyMatch(warning -> warning.contains("cause=network"));
      }
    };

    abstract String prepare(LangfuseOtelStub stub) throws IOException;

    abstract boolean attempted(LangfuseOtelStub stub, List<String> warnings);
  }

  @Nested
  @DisplayName("상세 결과 — 로컬 시험 도구의 진입점")
  class Details {

    @Test
    @DisplayName("차단은 질문별 확률·막은 질문·입력 토큰·지연을 싣는다")
    void rejectionCarriesProbabilitiesTokensAndLatency() {
      respond(
          """
          {"answers":[{"type":"predicate","name":"inappropriate_nickname","probability":0.93},
                      {"type":"predicate","name":"political_nickname","probability":0.01},
                      {"type":"predicate","name":"impersonation_nickname","probability":0.01}],
           "usage":{"input_tokens":120,"output_tokens":3}}
          """);

      NicknameAiJudge.Assessment assessment = activeJudge().assess(NICKNAME, UID, USER_ID, null);

      assertThat(assessment.outcome()).isEqualTo(NicknameAiJudge.Outcome.REJECTED);
      assertThat(assessment.questions())
          .containsExactly(
              new QuestionVerdict(INAPPROPRIATE, 0.93, false, true),
              new QuestionVerdict(POLITICAL, 0.01, false, false),
              new QuestionVerdict(IMPERSONATION, 0.01, false, false));
      assertThat(assessment.rejectedBy()).containsExactly(INAPPROPRIATE);
      assertThat(assessment.refused()).isFalse();
      assertThat(assessment.cause()).isNull();
      assertThat(assessment.keyboardReading()).isNull();
      assertThat(assessment.inputTokens()).isEqualTo(120L);
      assertThat(assessment.latency()).isGreaterThanOrEqualTo(Duration.ZERO);
    }

    @Test
    @DisplayName("보낸 자판 읽기를 싣는다")
    void carriesKeyboardReading() {
      respond(answers(0.99, 0.01));

      NicknameAiJudge.Assessment assessment =
          activeJudge().assess(KEYBOARD_NICKNAME, null, null, null);

      assertThat(assessment.keyboardReading()).isEqualTo("씨발년");
    }

    @Test
    @DisplayName("판정을 못 받아도 보낸 자판 읽기는 싣는다")
    void carriesKeyboardReadingOnFailure() {
      server.expect(requestTo(BASE_URL + "/v1/decisions")).andRespond(withServerError());

      NicknameAiJudge.Assessment assessment = activeJudge().assess("qudtls", null, null, null);

      assertThat(assessment.outcome()).isEqualTo(NicknameAiJudge.Outcome.UNAVAILABLE);
      assertThat(assessment.keyboardReading()).isEqualTo("병신");
    }

    @Test
    @DisplayName("기준값 미만은 통과이고 usage가 없으면 토큰 칸이 빈다")
    void passWithoutUsage() {
      respond(answers(0.1, 0.2));

      NicknameAiJudge.Assessment assessment = activeJudge().assess(NICKNAME, UID, USER_ID, null);

      assertThat(assessment.outcome()).isEqualTo(NicknameAiJudge.Outcome.PASSED);
      assertThat(assessment.questions())
          .extracting(QuestionVerdict::probability)
          .containsExactly(0.1, 0.2, 0.01);
      assertThat(assessment.rejectedBy()).isEmpty();
      assertThat(assessment.inputTokens()).isNull();
    }

    @Test
    @DisplayName("거부는 그 질문만 확률 없는 차단이다")
    void refusalIsRejectionWithoutProbability() {
      respond(
          """
          {"answers":[{"type":"refusal","name":"inappropriate_nickname"},
                      {"type":"predicate","name":"political_nickname","probability":0.3},
                      {"type":"predicate","name":"impersonation_nickname","probability":0.01}]}
          """);

      NicknameAiJudge.Assessment assessment = activeJudge().assess(NICKNAME, UID, USER_ID, null);

      assertThat(assessment.outcome()).isEqualTo(NicknameAiJudge.Outcome.REJECTED);
      assertThat(assessment.refused()).isTrue();
      assertThat(assessment.questions())
          .containsExactly(
              new QuestionVerdict(INAPPROPRIATE, null, true, true),
              new QuestionVerdict(POLITICAL, 0.3, false, false),
              new QuestionVerdict(IMPERSONATION, 0.01, false, false));
      assertThat(assessment.rejectedBy()).containsExactly(INAPPROPRIATE);
    }

    @Test
    @DisplayName("판정을 못 받으면 예외 없이 불가와 원인 종류를 돌려주고 WARN을 남기지 않는다")
    void failureIsValueWithoutWarning() {
      server.expect(requestTo(BASE_URL + "/v1/decisions")).andRespond(withServerError());

      try (CapturedLogs logs = CapturedLogs.of(NicknameAiJudge.class)) {
        NicknameAiJudge judge = activeJudge();

        NicknameAiJudge.Assessment assessment = judge.assess(NICKNAME, UID, USER_ID, null);

        assertThat(assessment.outcome()).isEqualTo(NicknameAiJudge.Outcome.UNAVAILABLE);
        assertThat(assessment.cause()).isEqualTo("http-500");
        assertThat(assessment.questions()).isEmpty();
        assertThat(assessment.rejectedBy()).isEmpty();
        assertThat(assessment.latency()).isNotNull();
        // 관측 도구가 세는 실패 로그는 저장을 막은 실패(judge)뿐이다.
        assertThat(logs.warnings()).isEmpty();
      }
    }

    @Test
    @DisplayName("소켓 시간 초과는 원인 종류 timeout이다")
    void timeoutCause() {
      server
          .expect(requestTo(BASE_URL + "/v1/decisions"))
          .andRespond(withException(new SocketTimeoutException("read timed out")));

      assertThat(activeJudge().assess(NICKNAME, UID, USER_ID, null).cause()).isEqualTo("timeout");
    }

    @Test
    @DisplayName("응답 형식 이상도 불가이고, 응답에 있던 입력 토큰은 그대로 싣는다")
    void malformedKeepsInputTokens() {
      respond(
          """
          {"answers":[{"type":"predicate","name":"inappropriate_nickname","probability":0.1},
                      {"type":"predicate","name":"political_nickname","probability":1.5},
                      {"type":"predicate","name":"impersonation_nickname","probability":0.01}],
           "usage":{"input_tokens":120}}
          """);

      NicknameAiJudge.Assessment assessment = activeJudge().assess(NICKNAME, UID, USER_ID, null);

      assertThat(assessment.outcome()).isEqualTo(NicknameAiJudge.Outcome.UNAVAILABLE);
      assertThat(assessment.cause()).isEqualTo("malformed:probability-out-of-range");
      assertThat(assessment.inputTokens()).isEqualTo(120L);
    }

    @Test
    @DisplayName("지연은 HTTP 호출에 걸린 시간을 잰다")
    void latencyCoversTheCall() {
      server
          .expect(requestTo(BASE_URL + "/v1/decisions"))
          .andRespond(
              request -> {
                try {
                  Thread.sleep(80);
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                  throw new IOException(e);
                }
                return withSuccess(answers(0.1, 0.1), MediaType.APPLICATION_JSON)
                    .createResponse(request);
              });

      NicknameAiJudge.Assessment assessment = activeJudge().assess(NICKNAME, UID, USER_ID, null);

      assertThat(assessment.latency()).isGreaterThanOrEqualTo(Duration.ofMillis(80));
    }

    @Test
    @DisplayName("꺼져 있으면 부르지 않고 꺼짐을 돌려준다 — 읽기·질문별 판정·지연·토큰이 모두 빈다")
    void disabledIsNotCalled() {
      NicknameAiJudge judge =
          new NicknameAiJudge(
              new NicknameAiProperties(false, KEY, BASE_URL, null, null),
              never(),
              neverThresholds(),
              recorder(NO_LANGFUSE));

      NicknameAiJudge.Assessment assessment =
          judge.assess(KEYBOARD_NICKNAME, null, null, "local-cli");

      assertThat(assessment)
          .isEqualTo(
              new NicknameAiJudge.Assessment(
                  NicknameAiJudge.Outcome.DISABLED, null, List.of(), null, null, null, null));
    }

    @Test
    @DisplayName("저장 경로의 판정과 같은 답이다")
    void agreesWithJudge() {
      respond(answers(0.93, 0.2));
      respond(answers(0.93, 0.2));
      NicknameAiJudge judge = activeJudge();

      NicknameAiJudge.Assessment judged = judge.judge(NICKNAME, UID, USER_ID);
      NicknameAiJudge.Assessment assessment = judge.assess(NICKNAME, UID, USER_ID, null);

      assertThat(judged.outcome()).isEqualTo(NicknameAiJudge.Outcome.REJECTED);
      assertThat(assessment.outcome()).isEqualTo(judged.outcome());
      assertThat(assessment.questions()).isEqualTo(judged.questions());
      assertThat(assessment.thresholds()).isEqualTo(judged.thresholds());
    }

    @Test
    @DisplayName("계정 없는 호출은 userId를 비우고 메타 origin에 출처를 단다 — 나머지 기록은 저장 경로와 같다")
    void localRecordHasOriginAndNoUser() throws Exception {
      LangfuseExporter langfuse = mock(LangfuseExporter.class);
      respond(answers(0.93, 0.01));

      activeJudge(langfuse).assess(NICKNAME, null, null, "local-cli");

      @SuppressWarnings("unchecked")
      ArgumentCaptor<Supplier<LangfuseGeneration>> captor = ArgumentCaptor.forClass(Supplier.class);
      verify(langfuse, times(1)).export(anyString(), captor.capture());
      LangfuseGeneration generation = captor.getValue().get();
      assertThat(generation.traceName()).isEqualTo("nickname-ai-check");
      assertThat(generation.name()).isEqualTo("nickname-ai:judge");
      assertThat(generation.userId()).isNull();
      assertThat(generation.metadata())
          .isEqualTo(
              Map.of(
                  "verdict",
                  "rejected",
                  "rejectedBy",
                  INAPPROPRIATE,
                  "thresholds",
                  DEFAULT_THRESHOLD_VALUES,
                  "thresholdSources",
                  DEFAULT_THRESHOLD_SOURCES,
                  "timeoutMs",
                  5000L,
                  "promptHash",
                  promptHash(),
                  "origin",
                  "local-cli"));
    }
  }

  @Nested
  @DisplayName("키 보호")
  class KeyProtection {

    @Test
    @DisplayName("켜질 때 남기는 로그에 키가 없다")
    void startupLogOmitsKey() {
      try (CapturedLogs logs = CapturedLogs.of(NicknameAiJudge.class)) {
        activeJudge();

        assertThat(logs.infos()).singleElement().asString().contains("켜짐");
        assertThat(allMessages(logs)).noneMatch(message -> message.contains(KEY));
      }
    }

    @Test
    @DisplayName("설정 문자열에 키가 찍히지 않는다")
    void propertiesToStringMasksKey() {
      assertThat(new NicknameAiProperties(true, KEY, BASE_URL, null, null).toString())
          .doesNotContain(KEY)
          .contains("****");
    }
  }

  private NicknameAiJudge activeJudge() {
    return activeJudge(NO_LANGFUSE);
  }

  private NicknameAiJudge activeJudge(LangfuseExporter langfuse) {
    return judgeWith(DEFAULT_THRESHOLDS, langfuse);
  }

  /** 정해 둔 기준값 묶음을 읽는 켜진 판정기. */
  private NicknameAiJudge judgeWith(Snapshot thresholds) {
    return judgeWith(thresholds, NO_LANGFUSE);
  }

  private NicknameAiJudge judgeWith(Snapshot thresholds, LangfuseExporter langfuse) {
    return new NicknameAiJudge(
        new NicknameAiProperties(true, KEY, BASE_URL, null, null),
        builder(),
        () -> thresholds,
        recorder(langfuse));
  }

  /** 장부를 쓰지 않는 기록 부품 — 꺼진(또는 mock) 기록기는 {@code active()}가 거짓이라 장부에 적지 않고 전송만 넘긴다. */
  private static NicknameAiTraceRecorder recorder(LangfuseExporter langfuse) {
    return new NicknameAiTraceRecorder(
        langfuse,
        mock(NicknameAiTraceRepository.class),
        mock(PlatformTransactionManager.class),
        Clock.systemUTC());
  }

  /** 기준값을 읽으면 실패한다 — 꺼진 판정기는 Redis도 읽지 않는다는 증거다. */
  private static Supplier<Snapshot> neverThresholds() {
    return () -> {
      throw new AssertionError("꺼진 판정기가 기준값을 읽었다");
    };
  }

  /** 공개 생성자가 받는 기준값 부품 — Redis 대신 정해 둔 묶음을 돌려준다. */
  private static NicknameAiThresholds thresholdsComponent(Snapshot snapshot) {
    NicknameAiThresholds thresholds = mock(NicknameAiThresholds.class);
    given(thresholds.snapshot()).willReturn(snapshot);
    return thresholds;
  }

  /** 질문마다 다른 기준값 — 출처는 모두 Redis다. */
  private static Snapshot thresholds(double inappropriate, double political, double impersonation) {
    return new Snapshot(
        new Threshold(inappropriate, Source.REDIS),
        new Threshold(political, Source.REDIS),
        new Threshold(impersonation, Source.REDIS));
  }

  private Supplier<RestClient.Builder> builder() {
    return () -> builder;
  }

  /** 빌더를 꺼내면 실패한다 — 꺼진 판정기가 클라이언트를 만들지조차 않는다는 증거다. */
  private static Supplier<RestClient.Builder> never() {
    return () -> {
      throw new AssertionError("꺼진 판정기가 HTTP 클라이언트를 만들었다");
    };
  }

  private void respond(String body) {
    server
        .expect(requestTo(BASE_URL + "/v1/decisions"))
        .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
  }

  /** 세 질문 모두 predicate로 답한 응답 본문 — 사칭은 낮은 값(0.01)이다. */
  private static String answers(double inappropriate, double political) {
    return answers(inappropriate, political, 0.01);
  }

  /** 세 질문 모두 predicate로 답한 응답 본문. */
  private static String answers(double inappropriate, double political, double impersonation) {
    return """
        {"answers":[{"type":"predicate","name":"inappropriate_nickname","probability":%s},
                    {"type":"predicate","name":"political_nickname","probability":%s},
                    {"type":"predicate","name":"impersonation_nickname","probability":%s}]}
        """
        .formatted(inappropriate, political, impersonation);
  }

  private static List<String> allMessages(CapturedLogs logs) {
    List<String> all = new ArrayList<>();
    all.addAll(logs.infos());
    all.addAll(logs.warnings());
    all.addAll(logs.errors());
    return all;
  }

  /** 문서화한 산식 그대로 다시 계산한다 — 모델·이름표 둘·세 지시문을 요청 순서대로 NUL로 이은 SHA-256. */
  private static String promptHash() throws Exception {
    return sha256(
        NicknameAiJudge.MODEL
            + "\0"
            + NicknameAiJudge.NICKNAME_LABEL
            + "\0"
            + NicknameAiJudge.KEYBOARD_READING_LABEL
            + "\0"
            + NicknameAiJudge.INAPPROPRIATE_INSTRUCTIONS
            + "\0"
            + NicknameAiJudge.POLITICAL_INSTRUCTIONS
            + "\0"
            + NicknameAiJudge.IMPERSONATION_INSTRUCTIONS);
  }

  private static String sha256(String text) throws Exception {
    return HexFormat.of()
        .formatHex(
            MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
  }
}
