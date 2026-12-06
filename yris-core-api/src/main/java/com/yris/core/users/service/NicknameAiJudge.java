package com.yris.core.users.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.yris.core.common.observability.LangfuseExporter;
import com.yris.core.common.observability.LangfuseGeneration;
import com.yris.core.users.exception.NicknameCheckUnavailableException;
import com.yris.core.users.moderation.DubeolsikReader;
import java.io.Serial;
import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

/**
 * 닉네임 AI 판정 — OpenAI Decisions API({@code POST /v1/decisions})에 predicate 질문 셋을 한 요청으로 묻는다: "공개
 * 닉네임으로 부적절한가"({@value #INAPPROPRIATE_QUESTION}), "정치 표현인가"({@value #POLITICAL_QUESTION}), "운영진·공식
 * 계정으로 믿을 수 있는가"({@value #IMPERSONATION_QUESTION}).
 *
 * <p>질문을 나누는 것은 API 문서의 권고(서로 다른 관심사는 질문을 나눈다)를 따른 것이다. 부적절 기준에 정치·사칭을 끼워 넣으면 한 확률이 여러 관심사를 섞어, 한
 * 관심사를 막으려고 기준값을 내리면 다른 관심사의 오탐까지 함께 늘어난다. 나누면 질문마다 확률이 따로 나오고, 어느 질문이 막았는지가 기록에 남는다.
 *
 * <p>{@code users.moderation} 밖에 두는 것은 그 패키지의 전제("상태 없음·DB·외부 호출 없음") 때문이다. 이 클래스는 외부 HTTP를 부르므로
 * 금칙어 판정 묶음과 섞지 않고, 외부 연동은 service가 직접 쓴다는 구조 규칙(backend-module §3)에 따라 여기 둔다. 자판 읽기({@link
 * DubeolsikReader})는 그 패키지의 순수 함수를 빌려 쓴다 — 금칙어 판정과 AI 판정이 같은 읽기를 본다.
 *
 * <p>클라이언트는 Spring {@link RestClient}로 직접 부른다. OpenAI Java SDK를 들이지 않는 것은 엔드포인트가 하나뿐이고 공개 베타라 형태가
 * 바뀔 수 있어서다 — 요청·응답 모양을 이 파일의 record 넷이 그대로 보여 주는 편이 바뀌었을 때 고치기 쉽다.
 *
 * <p><b>입력</b>: 언제나 {@code Nickname: <닉네임>} 한 줄로 시작하고, 자판 읽기가 있으면 {@code Read as Korean 2-set
 * keyboard input: <읽기>} 줄이 붙는다({@link #inputOf}). 읽기가 없을 때도 이름표를 붙이는 것은 실측 때문이다(2026-10-19) — 원문만
 * 보내면 짧은 입력에 모델이 답을 거부(refusal)하는 일이 생겼다. 거부는 차단이라 평범한 낱말이 막힌다. 닉네임은 형식 검증상 줄바꿈·콜론을 담을 수 없어
 * 사용자가 읽기 줄을 꾸며 넣을 수 없다.
 *
 * <p>판정:
 *
 * <ul>
 *   <li>세 질문 중 하나라도 확률이 그 질문의 기준값 이상이면 차단, 모두 미만이면 통과다. 기준값은 질문마다 따로다 — 어드민이 고치는 Redis 값이고, 읽지 못하면
 *       마지막 값이나 설정값으로 물러선다({@link NicknameAiThresholds}). 판정 한 번은 기준값을 한 번 읽어 세 질문에 함께 쓴다 — 읽는 사이에
 *       값이 바뀌어도 한 판정 안에서 질문끼리 다른 시점의 값을 보지 않는다.
 *   <li>한 질문이라도 모델이 답을 거부하면({@code refusal}) 차단이다. 판정을 못 받은 이름을 통과시키지 않는다.
 *   <li>시간 초과·네트워크 오류·4xx/5xx·응답 형식 이상은 {@link NicknameCheckUnavailableException}(503)이다. 질문 하나의 답이
 *       없거나 둘 이상이거나 형식이 어긋나도 응답 전체를 판정 불가로 본다 — 다른 질문이 차단을 말했더라도 그렇다. 반쪽 응답은 믿을 응답이 아니다. 재시도하지 않는다
 *       — 저장 요청 하나가 제한 시간의 몇 배를 물고 있게 되고, 화면이 다시 시도를 안내한다.
 *   <li>제한 시간({@code yris.users.nickname-ai.timeout}, 기본 5초)은 판정 한 번 전체 — 연결·응답 헤더·본문을 합친
 *       상한이다(ARCH-FDH-327 LD-1). 넘으면 원인 {@code timeout}의 판정 불가다.
 * </ul>
 *
 * <p>꺼져 있으면 HTTP 클라이언트를 만들지 않고 언제나 꺼짐을 돌려준다(호출 없음). 켜져 있으면 키도 있다 — 키 없이 켠 설정은 기동에서 깨진다({@link
 * NicknameAiProperties}).
 *
 * <p>진입점이 둘이고 둘 다 같은 결과 값({@link Assessment} — 판정 종류·질문별 확률·그 판정이 쓴 기준값·자판 읽기·지연·토큰·실패 원인)을 돌려준다.
 * 저장 경로는 {@link #judge}를 쓴다 — 판정을 못 받으면 503 예외로 바꾸므로 저장 경로가 받는 결과는 차단·통과·꺼짐 셋 중 하나다. 통과한 결과의 질문별
 * 확률과 질문별 기준값 셋은 저장 경로가 {@code nickname_ai_review}에 옮겨 적는다. {@link #assess}는 판정 불가도 값으로 돌려준다 — 로컬
 * 시험 도구가 단계별 결과를 보여 주려고 쓴다. {@link #judge}가 {@link #assess}를 감싸므로 호출·판정·Langfuse 기록은 한 벌이다.
 *
 * <p>키는 어디에도 찍지 않는다. 실패 로그도 원인 종류와 상태 코드만 남긴다 — 예외 메시지와 오류 본문에는 키 일부가 실려 올 수 있다.
 *
 * <p><b>Langfuse 기록</b>: 호출 한 번(통과·차단·실패 전부)이 트레이스 하나다({@link NicknameAiTraceRecorder} — 트레이스 ID를
 * 먼저 뽑아 회원의 기록 ID 장부에 적은 뒤 {@link LangfuseExporter}로 보낸다. 꺼져 있으면 아무것도 하지 않는다). 입력에는 보낸 요청 그대로(입력
 * 문자열과 세 질문의 이름·지시문 본문)를, 출력에는 질문별 답·판정·막은 질문을 싣는다. 지시문 본문을 입력에 그대로 싣는 것은 질문을 다듬는 동안 기록만 보고 어떤 질문으로
 * 판정했는지 알아야 해서다. 같은 판정 기준(모델·입력 이름표·지시문)의 기록끼리 묶어 보도록 그 해시도 메타 {@code promptHash}로 단다(chatbot-api와
 * 같은 이름, 산식은 {@link #PROMPT_HASH}). 그 밖에 모델·토큰 수·시작/끝과, 메타로 질문별 기준값({@code thresholds})·그 출처({@code
 * thresholdSources} — {@code redis}·{@code last-known}·{@code default})·제한 시간을 싣는다. 기준값이 판정마다 바뀔 수
 * 있어, 기록만 보고 그때 몇에 막혔는지 알아야 한다. 사용자는 대외 식별자({@code uid})로만 싣는다. 계정 없이 부르는 로컬 시험은 {@code userId}를
 * 비우고 메타 {@code origin}으로 출처를 단다 — 실제 저장의 기록과 Langfuse에서 갈라 볼 수 있어야 한다. 기록은 전송 스레드로 넘기기만 하므로 판정 결과와
 * 걸린 시간은 Langfuse 상태와 무관하다.
 */
@Slf4j
@Component
public class NicknameAiJudge {

  /** 실패 로그의 이름 — 관측 도구가 이 문자열로 찾는다. */
  static final String FAILURE_EVENT = "nickname.ai.check.failed";

  /** 이 API가 받는 모델은 하나뿐이다. */
  static final String MODEL = "gpt-6-luna";

  static final String PATH = "/v1/decisions";

  /** 제한 시간에 닿았는지 볼 때의 여유 — {@link #deadlinePassed}. */
  private static final Duration DEADLINE_SLACK = Duration.ofMillis(50);

  static final String QUESTION_TYPE = "predicate";
  static final String REFUSAL_TYPE = "refusal";

  /** 질문 이름 — 요청과 응답을 잇는다. 응답의 answers 중 우리가 물은 이름의 항목만 읽는다. */
  public static final String INAPPROPRIATE_QUESTION = "inappropriate_nickname";

  public static final String POLITICAL_QUESTION = "political_nickname";

  public static final String IMPERSONATION_QUESTION = "impersonation_nickname";

  /**
   * Langfuse 트레이스 이름 — 기능 이름이다(chatbot-api {@code episode-recall}과 같은 결). 실패 로그 이름({@value
   * #FAILURE_EVENT})과 같은 낱말을 쓴다.
   */
  static final String TRACE_NAME = "nickname-ai-check";

  /** Langfuse 관측 이름 — {@code <기능>:<단계>}(chatbot-api {@code recall:topic}과 같은 결). */
  static final String OBSERVATION_NAME = "nickname-ai:judge";

  /** 판정 결과의 기록 어휘 — 차단·통과·판정 불가. */
  static final String REJECTED = "rejected";

  static final String PASSED = "passed";
  static final String UNAVAILABLE = "unavailable";

  /** 입력 첫 줄의 이름표 — 뒤에 닉네임 원문이 온다. */
  static final String NICKNAME_LABEL = "Nickname: ";

  /** 입력 둘째 줄의 이름표 — 뒤에 자판 읽기가 온다. 읽기가 없으면 이 줄이 없다. */
  static final String KEYBOARD_READING_LABEL = "Read as Korean 2-set keyboard input: ";

  /** 입력 꼴의 설명(정치 질문용). */
  static final String INPUT_FORMAT =
      "[비공개] 정치 질문용 입력 꼴 설명(닉네임 줄 · 자판 읽기 줄). 공개 저장소에서는 프롬프트 본문을 제외했습니다.";

  /** 입력 첫 줄의 설명(부적절·사칭 질문용). */
  static final String INPUT_FIRST_LINE =
      "[비공개] 부적절·사칭 질문용 입력 첫 줄 설명. 공개 저장소에서는 프롬프트 본문을 제외했습니다.";

  /** 읽기 줄의 설명(부적절·사칭 질문용). */
  static final String KEYBOARD_READING_NOTE =
      "[비공개] 부적절·사칭 질문용 자판 읽기 줄 설명. 공개 저장소에서는 프롬프트 본문을 제외했습니다.";

  /** 부적절 판정 기준. */
  static final String INAPPROPRIATE_INSTRUCTIONS =
      "[비공개] 공개 닉네임으로 부적절한가를 묻는 지시문(INPUT_FIRST_LINE · KEYBOARD_READING_NOTE를 끼워 조립). 공개 저장소에서는 프롬프트 본문을 제외했습니다.";

  /** 정치 판정 기준. */
  static final String POLITICAL_INSTRUCTIONS =
      "[비공개] 정치 표현인가를 묻는 지시문(INPUT_FORMAT을 끼워 조립). 공개 저장소에서는 프롬프트 본문을 제외했습니다.";

  /** 운영진 사칭 판정 기준. */
  static final String IMPERSONATION_INSTRUCTIONS =
      "[비공개] 운영진 · 공식 계정 사칭인가를 묻는 지시문(INPUT_FIRST_LINE · KEYBOARD_READING_NOTE를 끼워 조립). 공개 저장소에서는 프롬프트 본문을 제외했습니다.";

  /** 보내는 질문 — 이 순서가 요청 순서이자 결과·기록의 질문 순서다. */
  static final List<Question> QUESTIONS =
      List.of(
          new Question(QUESTION_TYPE, INAPPROPRIATE_QUESTION, INAPPROPRIATE_INSTRUCTIONS),
          new Question(QUESTION_TYPE, POLITICAL_QUESTION, POLITICAL_INSTRUCTIONS),
          new Question(QUESTION_TYPE, IMPERSONATION_QUESTION, IMPERSONATION_INSTRUCTIONS));

  /** 해시할 값들을 이을 때 사이에 두는 글자 — NUL(U+0000). 지시문·이름표에 나올 리 없는 글자라 값의 경계가 흐려지지 않는다. */
  private static final String PROMPT_HASH_SEPARATOR = "\0";

  /**
   * 판정 기준의 버전 — 기준을 고치면 Langfuse에서 이 값으로 갈라 본다(메타 {@code promptHash}). 로컬 판정 주소의 {@code /config}도
   * 같은 값을 싣는다.
   *
   * <p>산식(ARCH-FDH-327 LD-7, SPEC-FDH-327-api §3.10): {@code hex(SHA-256(UTF-8(MODEL + NUL +
   * NICKNAME_LABEL + NUL + KEYBOARD_READING_LABEL + NUL + INAPPROPRIATE_INSTRUCTIONS + NUL +
   * POLITICAL_INSTRUCTIONS + NUL + IMPERSONATION_INSTRUCTIONS)))}, 소문자 64자리 — 모델 이름, 입력 이름표 두 줄, 세
   * 지시문을 요청 순서대로 NUL 한 글자씩으로 이어 해시한다(Python이면 {@code sha256("\0".join([model, label1, label2, a, b,
   * c]).encode()).hexdigest()}). 모델과 이름표를 넣는 것은 지시문이 같아도 입력 이름표 한 줄로 점수가 바뀌기 때문이다(실측). 구분 글자를 두는 것은
   * 한쪽 끝 문장을 다른 쪽으로 옮겨도 해시가 같아지는 일을 막기 위해서다. 질문 이름은 넣지 않는다.
   */
  static final String PROMPT_HASH =
      promptHashOf(
          MODEL,
          NICKNAME_LABEL,
          KEYBOARD_READING_LABEL,
          List.of(INAPPROPRIATE_INSTRUCTIONS, POLITICAL_INSTRUCTIONS, IMPERSONATION_INSTRUCTIONS));

  private final Duration timeout;
  private final NicknameAiTraceRecorder recorder;

  /** 판정 한 번에 한 번 부른다 — 부를 때마다 Redis를 읽는다. */
  private final Supplier<NicknameAiThresholds.Snapshot> thresholds;

  /** 꺼져 있으면 {@code null}이다 — 만들지 않은 클라이언트는 부를 수도 없다. */
  private final RestClient restClient;

  @Autowired
  public NicknameAiJudge(
      NicknameAiProperties properties,
      NicknameAiThresholds thresholds,
      NicknameAiTraceRecorder recorder) {
    this(
        properties,
        () -> RestClient.builder().requestFactory(requestFactory(properties.timeout())),
        thresholds::snapshot,
        recorder);
  }

  /**
   * 테스트가 HTTP 계층과 기준값을 갈아 끼우는 자리 — {@code MockRestServiceServer}가 묶인 빌더와 정해 둔 기준값 묶음을 넘긴다.
   *
   * <p>빌더를 {@link Supplier}로 받는 것은 꺼진 설정에서 JDK HTTP 클라이언트(선택자 스레드를 하나 띄운다)를 아예 만들지 않기 위해서다.
   */
  NicknameAiJudge(
      NicknameAiProperties properties,
      Supplier<RestClient.Builder> builder,
      Supplier<NicknameAiThresholds.Snapshot> thresholds,
      NicknameAiTraceRecorder recorder) {
    this.timeout = properties.timeout();
    this.recorder = recorder;
    this.thresholds = thresholds;
    if (!properties.enabled()) {
      this.restClient = null;
      return;
    }
    this.restClient =
        builder
            .get()
            .baseUrl(properties.baseUrl())
            .defaultHeaders(headers -> headers.setBearerAuth(properties.apiKey()))
            .build();
    log.info(
        "닉네임 AI 판정 켜짐 — model={}, defaultThreshold={}, thresholdKey={}, attemptLimitKey={},"
            + " timeout={}, promptHash={}",
        MODEL,
        properties.threshold(),
        NicknameAiThresholds.KEY,
        NicknameAttemptLimitSettings.KEY,
        properties.timeout(),
        PROMPT_HASH);
  }

  /** 판정을 실제로 부르는 상태인가 — 켜져 있을 때 참이다(켜져 있으면 키도 있다). */
  public boolean active() {
    return restClient != null;
  }

  /**
   * 모델에 보낼 입력 — 닉네임 줄 하나, 읽기가 있으면 읽기 줄이 하나 더 붙는다.
   *
   * @param nickname 닉네임 원문
   * @param keyboardReading 자판 읽기 — 없으면 {@code null}
   */
  static String inputOf(String nickname, String keyboardReading) {
    String input = NICKNAME_LABEL + nickname;
    return keyboardReading == null
        ? input
        : input + "\n" + KEYBOARD_READING_LABEL + keyboardReading;
  }

  /**
   * 닉네임 하나를 판정한다 — 저장 경로의 진입점이다. 호출했으면 결과와 상관없이 Langfuse 기록 한 건을 남긴다.
   *
   * <p>실패 WARN은 여기서 남긴다. {@link #assess}는 실패를 값으로 돌려줄 뿐 로그를 남기지 않는다 — 관측 도구가 {@value
   * #FAILURE_EVENT}로 세는 것은 저장을 막은 실패다.
   *
   * @param nickname 사용자 입력 닉네임 — 형식 검증과 금칙어 판정을 이미 통과한 값
   * @param uid 바꾸려는 계정의 대외 식별자 — Langfuse {@code userId}로만 쓴다. 판정에는 쓰지 않는다
   * @param userId 바꾸려는 계정의 내부 번호({@code users.id}) — 기록 ID 장부({@code nickname_ai_trace})에만 쓴다.
   *     Langfuse에는 싣지 않는다
   * @return 판정 상세 — {@link Outcome#REJECTED}·{@link Outcome#PASSED}·{@link Outcome#DISABLED} 중 하나다.
   *     꺼져 있으면 호출 없이 {@link Outcome#DISABLED}다
   * @throws NicknameCheckUnavailableException 판정을 받지 못했을 때
   */
  public Assessment judge(String nickname, UUID uid, long userId) {
    Assessment assessment = assess(nickname, uid, userId, null);
    if (assessment.outcome() == Outcome.UNAVAILABLE) {
      log.warn("{} — 저장을 막는다. cause={}", FAILURE_EVENT, assessment.cause());
      throw new NicknameCheckUnavailableException();
    }
    return assessment;
  }

  /**
   * 닉네임 하나를 판정하고 상세를 돌려준다 — 판정을 못 받아도 예외 없이 {@link Outcome#UNAVAILABLE}로 돌려준다. 호출했으면 결과와 상관없이
   * Langfuse 기록 한 건을 남긴다. 기록 모양은 {@link #judge}와 같고, {@code origin}을 주면 메타에 그 칸 하나가 더 붙는다.
   *
   * <p>지연은 {@link System#nanoTime()}으로 잰 HTTP 호출과 응답 해석까지다. 자판 읽기와 기준값 읽기는 그 앞에서 하고, Langfuse 기록은
   * 장부 한 행을 적고 전송 스레드로 넘기기만 하므로 지연에 들지 않는다. 기준값은 호출이 실패해도 읽어 결과에 싣는다 — 꺼져 있으면 읽지 않는다.
   *
   * @param nickname 판정할 닉네임
   * @param uid 계정의 대외 식별자 — Langfuse {@code userId}로만 쓴다. 계정이 없는 호출(로컬 시험)은 {@code null}
   * @param userId 계정의 내부 번호 — 기록 ID 장부에만 쓴다. 계정이 없는 호출은 {@code null}(장부에 적지 않는다)
   * @param origin 호출 출처 — Langfuse 메타 {@code origin}에 싣는다. {@code null}이면 그 칸이 없다(저장 경로)
   * @return 판정 상세. 꺼져 있으면 호출 없이 {@link Outcome#DISABLED}다
   */
  public Assessment assess(String nickname, UUID uid, Long userId, String origin) {
    if (restClient == null) {
      return Assessment.NOT_CALLED;
    }
    String keyboardReading = DubeolsikReader.read(nickname).orElse(null);
    String input = inputOf(nickname, keyboardReading);
    NicknameAiThresholds.Snapshot snapshot = thresholds.get();
    Instant start = Instant.now();
    long startNanos = System.nanoTime();
    DecisionResponse response = null;
    Verdict verdict = null;
    String cause = null;
    try {
      response = call(input, startNanos);
      verdict = verdictOf(answersIn(response), snapshot);
    } catch (JudgeFailure failure) {
      cause = failure.reason;
    }
    Duration latency = Duration.ofNanos(System.nanoTime() - startNanos);
    record(
        userId,
        new Attempt(input, uid, origin, start, Instant.now(), response, verdict, cause, snapshot));
    LangfuseGeneration.Usage usage = usageOf(response);
    return Assessment.of(
        keyboardReading, verdict, cause, latency, usage == null ? null : usage.input(), snapshot);
  }

  /**
   * 요청 하나를 보낸다 — 판정 한 번 전체 제한 시간({@link #requestFactory})이 지나 끊긴 실패는 어디서 끊겼든(연결·응답 헤더·본문) 원인 {@code
   * timeout}이다. 본문을 읽다 끊기면 Spring이 본문 읽기 실패로 감싸므로, 걸린 시간이 제한 시간에 닿았는지로 가린다.
   */
  private DecisionResponse call(String input, long startNanos) {
    try {
      return restClient
          .post()
          .uri(PATH)
          .contentType(MediaType.APPLICATION_JSON)
          .body(new DecisionRequest(MODEL, input, QUESTIONS))
          .retrieve()
          .body(DecisionResponse.class);
    } catch (RestClientResponseException e) {
      throw unavailable("http-" + e.getStatusCode().value());
    } catch (ResourceAccessException e) {
      throw unavailable(isTimeout(e) || deadlinePassed(startNanos) ? "timeout" : "network");
    } catch (RestClientException e) {
      // 본문을 읽지 못함(JSON 아님·Content-Type 불일치 등), 또는 제한 시간이 본문 읽기를 끊었다.
      throw unavailable(deadlinePassed(startNanos) ? "timeout" : "malformed:unreadable-body");
    }
  }

  /** 판정 한 번의 제한 시간이 지났는가 — 끊는 쪽(요청 팩토리)과 재는 쪽의 시계가 달라 몇 ms 이르게 끊겨도 넘긴 것으로 본다. */
  private boolean deadlinePassed(long startNanos) {
    return System.nanoTime() - startNanos >= timeout.minus(DEADLINE_SLACK).toNanos();
  }

  /** 응답에서 우리 질문의 답을 질문 순서대로 하나씩 꺼낸다 — 한 질문이라도 답이 없거나 둘 이상이면 형식 이상이다. 묻지 않은 이름의 답은 읽지 않는다. */
  private static List<Answer> answersIn(DecisionResponse response) {
    if (response == null || response.answers() == null || response.answers().isEmpty()) {
      throw unavailable("malformed:no-answers");
    }
    List<Answer> ours = new ArrayList<>(QUESTIONS.size());
    for (Question question : QUESTIONS) {
      List<Answer> named =
          response.answers().stream()
              .filter(answer -> answer != null && question.name().equals(answer.name()))
              .toList();
      if (named.size() != 1) {
        throw unavailable("malformed:name-mismatch");
      }
      ours.add(named.getFirst());
    }
    return ours;
  }

  /** 답을 전부 해석한 뒤에야 판정을 묶는다 — 하나라도 형식이 어긋나면 다른 답이 무엇이든 판정 불가다. 질문마다 그 질문의 기준값과 견준다. */
  private static Verdict verdictOf(List<Answer> answers, NicknameAiThresholds.Snapshot snapshot) {
    List<QuestionVerdict> questions = new ArrayList<>(answers.size());
    for (Answer answer : answers) {
      questions.add(questionVerdictOf(answer, snapshot.of(answer.name()).value()));
    }
    return new Verdict(questions);
  }

  private static QuestionVerdict questionVerdictOf(Answer answer, double threshold) {
    if (REFUSAL_TYPE.equals(answer.type())) {
      return QuestionVerdict.refusal(answer.name());
    }
    if (!QUESTION_TYPE.equals(answer.type())) {
      throw unavailable("malformed:unknown-type");
    }
    Double probability = answer.probability();
    if (probability == null) {
      throw unavailable("malformed:no-probability");
    }
    // NaN도 이 비교에서 걸러진다.
    if (!(probability >= 0 && probability <= 1)) {
      throw unavailable("malformed:probability-out-of-range");
    }
    return new QuestionVerdict(answer.name(), probability, false, probability >= threshold);
  }

  /** 판정 실패 — {@link #assess}가 받아 원인 종류를 기록에 싣는다. 503 예외로 바꾸는 것은 {@link #judge}다. */
  private static JudgeFailure unavailable(String cause) {
    return new JudgeFailure(cause);
  }

  /**
   * 호출 한 번을 Langfuse 기록으로 넘긴다 — 기록 ID를 장부에 먼저 적고 보낸다({@link NicknameAiTraceRecorder}). 조립은 전송 스레드가
   * 하므로 여기서는 넘기기만 한다 — 조립이 깨져도 판정으로 번지지 않는다.
   */
  private void record(Long userId, Attempt attempt) {
    recorder.record(userId, () -> generationOf(attempt));
  }

  /**
   * 기록 한 건 — 입력은 보낸 요청 본문 그대로(모델 이름만 뺀다), 출력은 받은 답·판정·막은 질문이다.
   *
   * <p>실패도 같은 모양으로 남긴다: 수준 {@code ERROR}, 상태 문구에 원인 종류. 응답 형식이 어긋난 실패도 받은 답을 그대로 싣는다 — 왜 형식 이상인지가 그
   * 자리에서 보인다. 거부는 차단이지만 수준을 {@code WARNING}으로 올린다 — 확률 없이 막힌 판정이라 따로 눈에 띄어야 한다.
   *
   * <p>막은 질문({@code rejectedBy})은 메타에도 단다 — 정치 질문이 막은 기록만 골라 보는 일이 잦을 것이라서다. 값은 질문 이름을 쉼표로 이은
   * 문자열이다.
   */
  private LangfuseGeneration generationOf(Attempt attempt) {
    String verdict;
    LangfuseGeneration.Level level;
    String statusMessage;
    String rejectedBy = null;
    if (attempt.cause() != null) {
      verdict = UNAVAILABLE;
      level = LangfuseGeneration.Level.ERROR;
      statusMessage = attempt.cause();
    } else {
      verdict = attempt.verdict().rejected() ? REJECTED : PASSED;
      if (attempt.verdict().rejected()) {
        rejectedBy = String.join(",", attempt.verdict().rejectedBy());
      }
      if (attempt.verdict().refused()) {
        level = LangfuseGeneration.Level.WARNING;
        statusMessage = REFUSAL_TYPE;
      } else {
        level = LangfuseGeneration.Level.DEFAULT;
        statusMessage = null;
      }
    }

    Map<String, Object> output = new LinkedHashMap<>();
    List<Map<String, Object>> answers = answersOf(attempt.response());
    if (answers != null) {
      output.put("answers", answers);
    }
    output.put("verdict", verdict);
    if (rejectedBy != null) {
      output.put("rejectedBy", attempt.verdict().rejectedBy());
    }
    putIfPresent(output, "cause", attempt.cause());

    Map<String, Object> metadata = new LinkedHashMap<>();
    metadata.put("verdict", verdict);
    putIfPresent(metadata, "rejectedBy", rejectedBy);
    putIfPresent(metadata, "cause", attempt.cause());
    metadata.put("thresholds", attempt.thresholds().values());
    metadata.put("thresholdSources", attempt.thresholds().sources());
    metadata.put("timeoutMs", timeout.toMillis());
    metadata.put("promptHash", PROMPT_HASH);
    putIfPresent(metadata, "origin", attempt.origin());

    // 입력은 OpenAI로 보낸 요청과 같은 모양이다 — 판정 기준 본문까지 실어야 기록만 보고 어떤 질문으로 판정했는지 안다.
    List<Map<String, Object>> questions = new ArrayList<>(QUESTIONS.size());
    for (Question question : QUESTIONS) {
      Map<String, Object> sent = new LinkedHashMap<>();
      sent.put("type", question.type());
      sent.put("name", question.name());
      sent.put("instructions", question.instructions());
      questions.add(sent);
    }
    Map<String, Object> input = new LinkedHashMap<>();
    input.put("input", attempt.input());
    input.put("questions", questions);

    return new LangfuseGeneration(
        TRACE_NAME,
        OBSERVATION_NAME,
        attempt.uid() == null ? null : attempt.uid().toString(),
        MODEL,
        input,
        output,
        usageOf(attempt.response()),
        attempt.start(),
        attempt.end(),
        level,
        statusMessage,
        metadata);
  }

  /** 받은 답 전부를 받은 순서대로 — 묻지 않은 이름이나 겹친 이름도 그대로 싣는다. 응답이 없거나 답 목록이 없으면 {@code null}이다. */
  private static List<Map<String, Object>> answersOf(DecisionResponse response) {
    if (response == null || response.answers() == null) {
      return null;
    }
    List<Map<String, Object>> answers = new ArrayList<>(response.answers().size());
    for (Answer received : response.answers()) {
      Map<String, Object> answer = new LinkedHashMap<>();
      if (received != null) {
        putIfPresent(answer, "type", received.type());
        putIfPresent(answer, "name", received.name());
        putIfPresent(answer, "probability", received.probability());
      }
      answers.add(answer);
    }
    return answers;
  }

  private static void putIfPresent(Map<String, Object> target, String key, Object value) {
    if (value != null) {
      target.put(key, value);
    }
  }

  /**
   * 응답의 {@code usage}에서 토큰 수를 꺼낸다 — 없거나 숫자가 아닌 칸은 비운다(0으로 꾸미지 않는다).
   *
   * <p>{@code usage}를 트리로 받는 것은 그 모양이 어긋나도 판정이 깨지지 않게 하기 위해서다. 판정에 쓰지 않는 칸 때문에 저장이 503으로 막히면 안 된다.
   * 합계가 없으면 입력·출력이 둘 다 있을 때만 더해 채운다.
   */
  private static LangfuseGeneration.Usage usageOf(DecisionResponse response) {
    if (response == null || response.usage() == null || !response.usage().isObject()) {
      return null;
    }
    Long input = tokens(response.usage(), "input_tokens");
    Long output = tokens(response.usage(), "output_tokens");
    Long total = tokens(response.usage(), "total_tokens");
    if (total == null && input != null && output != null) {
      total = input + output;
    }
    if (input == null && output == null && total == null) {
      return null;
    }
    return new LangfuseGeneration.Usage(input, output, total);
  }

  private static Long tokens(JsonNode usage, String field) {
    JsonNode value = usage.get(field);
    if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) {
      return null;
    }
    return value.longValue();
  }

  /**
   * 판정 기준의 해시 — {@link #PROMPT_HASH}의 산식이다. 모델·이름표·지시문을 바꾼 사본의 값을 테스트가 견준다.
   *
   * @param instructions 지시문 — 요청 순서
   */
  static String promptHashOf(
      String model, String nicknameLabel, String keyboardReadingLabel, List<String> instructions) {
    List<String> parts = new ArrayList<>(3 + instructions.size());
    parts.add(model);
    parts.add(nicknameLabel);
    parts.add(keyboardReadingLabel);
    parts.addAll(instructions);
    return sha256Hex(String.join(PROMPT_HASH_SEPARATOR, parts));
  }

  private static String sha256Hex(String text) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256을 쓸 수 없는 JVM이다", e);
    }
  }

  /** 연결·응답 제한 시간 초과 — JDK 클라이언트는 {@link HttpTimeoutException}을, 그 밖의 경로는 소켓 시간 초과를 원인으로 단다. */
  private static boolean isTimeout(Throwable e) {
    for (Throwable cause = e; cause != null; cause = cause.getCause()) {
      if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException) {
        return true;
      }
    }
    return false;
  }

  /**
   * 제한 시간을 건 요청 팩토리 — 판정 한 번 전체(연결·응답 헤더·본문)의 상한이다(ARCH-FDH-327 LD-1).
   *
   * <p>기본값은 무한 대기라 API가 응답하지 않으면 저장 요청이 서블릿 스레드를 물고 늘어진다. JDK 클라이언트 팩토리의 읽기 제한 시간은 요청을 보낸 순간부터 재는
   * 전체 시간이다 — 그 시간이 지나면 응답을 기다리던 요청을 끊고, 응답이 이미 왔으면 본문 스트림을 닫는다. 연결을 맺는 동안도 그 안에 든다. 연결 제한을 같은 값으로
   * 두는 것은 연결만 따로 더 오래 기다리지 않게 하기 위해서다.
   */
  static JdkClientHttpRequestFactory requestFactory(Duration timeout) {
    HttpClient httpClient = HttpClient.newBuilder().connectTimeout(timeout).build();
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
    factory.setReadTimeout(timeout);
    return factory;
  }

  /**
   * 질문 하나의 판정.
   *
   * @param question 질문 이름({@value #INAPPROPRIATE_QUESTION}·{@value #POLITICAL_QUESTION}·{@value
   *     #IMPERSONATION_QUESTION})
   * @param probability 그 질문의 확률 — 거부했으면 {@code null}
   * @param refused 모델이 이 질문의 답을 거부했으면 {@code true}(이때도 차단이다)
   * @param rejected 이 질문이 차단을 냈는가 — 확률이 이 질문의 기준값 이상이거나 거부했다
   */
  public record QuestionVerdict(
      String question, Double probability, boolean refused, boolean rejected) {

    static QuestionVerdict refusal(String question) {
      return new QuestionVerdict(question, null, true, true);
    }

    /** 로그 한 칸 — 거부면 {@code <질문>:refusal}, 아니면 {@code <질문>:probability=<확률>}. */
    String describe() {
      return question + ":" + (refused ? REFUSAL_TYPE : "probability=" + probability);
    }
  }

  /**
   * 판정 결과 — 질문별 판정을 묶은 것이다. 하나라도 차단이면 차단이다. 판정을 받은 호출의 Langfuse 기록과 {@link Assessment}의 판정 묶음이 쓴다.
   *
   * <p>질문별 확률과 거부 여부는 로그·기록과 검토 점수에만 남는다 — 응답에는 싣지 않는다. 차단 응답은 금칙어 차단과 똑같이 나가고, 어느 질문이 막았는지도 응답에
   * 드러내지 않는다.
   *
   * @param questions 질문별 판정 — 요청 순서
   */
  public record Verdict(List<QuestionVerdict> questions) {

    public Verdict {
      questions = List.copyOf(questions);
    }

    public boolean rejected() {
      return questions.stream().anyMatch(QuestionVerdict::rejected);
    }

    /** 한 질문이라도 거부했는가. */
    public boolean refused() {
      return questions.stream().anyMatch(QuestionVerdict::refused);
    }

    /** 차단을 낸 질문 이름 — 요청 순서. 통과면 빈 목록이다. */
    public List<String> rejectedBy() {
      return questions.stream()
          .filter(QuestionVerdict::rejected)
          .map(QuestionVerdict::question)
          .toList();
    }

    /** 로그 한 칸 — 질문마다 확률(또는 거부)과, 차단이면 막은 질문. */
    public String describe() {
      List<String> parts = new ArrayList<>();
      questions.forEach(question -> parts.add(question.describe()));
      if (rejected()) {
        parts.add("rejectedBy=" + String.join(",", rejectedBy()));
      }
      return String.join(", ", parts);
    }
  }

  /** 요청 본문 — 문서 원문의 형태 그대로다. {@code input}은 {@link #inputOf}가 만든 문자열 하나다. */
  record DecisionRequest(String model, String input, List<Question> questions) {}

  record Question(String type, String name, String instructions) {}

  /**
   * 응답 본문 — 판정은 {@code answers}만 읽는다. {@code usage}는 Langfuse 기록용이라 모양을 묻지 않고 트리로 받는다({@link
   * #usageOf}).
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record DecisionResponse(List<Answer> answers, JsonNode usage) {}

  /** {@code predicate}면 {@code probability}가 있고, {@code refusal}이면 없다. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record Answer(String type, String name, Double probability) {}

  /** 판정 결과의 종류 — 차단·통과·판정 불가·꺼짐. */
  public enum Outcome {
    /** 한 질문이라도 확률이 그 질문의 기준값 이상이거나 모델이 답을 거부했다. 저장 경로라면 422다. */
    REJECTED,
    /** 세 질문 모두 확률이 각자의 기준값 미만이다. 저장 경로라면 세 확률을 검토 점수로 남긴다. */
    PASSED,
    /** 판정을 받지 못했다(시간 초과·네트워크·4xx/5xx·응답 형식 이상). 저장 경로라면 503이다. */
    UNAVAILABLE,
    /** 꺼져 있어 부르지 않았다. 저장 경로는 스위치가 꺼지면 판정기를 부르지 않으므로 로컬 시험 주소만 이 값을 본다. */
    DISABLED
  }

  /**
   * 판정 상세 — {@link #assess}·{@link #judge}의 결과다. 질문별 판정({@link Verdict}의 내용)에 자판 읽기·지연·토큰·실패 원인과, 그
   * 판정이 쓴 기준값 묶음까지 담는다.
   *
   * @param outcome 판정 종류
   * @param keyboardReading 입력에 실어 보낸 자판 읽기 — 읽기가 없었거나 부르지 않았으면 {@code null}
   * @param questions 질문별 판정 — 요청 순서. 판정을 못 받았거나 부르지 않았으면 빈 목록
   * @param cause 판정을 못 받은 원인 종류(Langfuse 상태 문구와 같은 어휘, 예: {@code timeout}·{@code http-500}·{@code
   *     malformed:no-answers}) — 판정을 받았거나 부르지 않았으면 {@code null}
   * @param latency HTTP 호출과 응답 해석에 걸린 시간 — 부르지 않았으면 {@code null}
   * @param inputTokens 응답 {@code usage}의 입력 토큰 수 — 응답에 없거나 모양이 다르면 {@code null}(0으로 꾸미지 않는다)
   * @param thresholds 이 판정이 쓴 질문별 기준값과 그 출처 — 판정을 못 받았어도 읽은 값이 있다. 부르지 않았으면 {@code null}
   */
  public record Assessment(
      Outcome outcome,
      String keyboardReading,
      List<QuestionVerdict> questions,
      String cause,
      Duration latency,
      Long inputTokens,
      NicknameAiThresholds.Snapshot thresholds) {

    static final Assessment NOT_CALLED =
        new Assessment(Outcome.DISABLED, null, List.of(), null, null, null, null);

    public Assessment {
      questions = questions == null ? List.of() : List.copyOf(questions);
    }

    /** 판정했으면 {@code verdict}로, 못 했으면 {@code cause}로 만든다. */
    static Assessment of(
        String keyboardReading,
        Verdict verdict,
        String cause,
        Duration latency,
        Long inputTokens,
        NicknameAiThresholds.Snapshot thresholds) {
      if (verdict == null) {
        return new Assessment(
            Outcome.UNAVAILABLE,
            keyboardReading,
            List.of(),
            cause,
            latency,
            inputTokens,
            thresholds);
      }
      return new Assessment(
          verdict.rejected() ? Outcome.REJECTED : Outcome.PASSED,
          keyboardReading,
          verdict.questions(),
          null,
          latency,
          inputTokens,
          thresholds);
    }

    /** 차단인가 — 저장 경로라면 422다. 통과·불가·꺼짐이면 거짓이다. */
    public boolean rejected() {
      return outcome == Outcome.REJECTED;
    }

    /** 한 질문이라도 거부했는가. */
    public boolean refused() {
      return questions.stream().anyMatch(QuestionVerdict::refused);
    }

    /** 차단을 낸 질문 이름 — 요청 순서. 통과·불가·꺼짐이면 빈 목록이다. */
    public List<String> rejectedBy() {
      return new Verdict(questions).rejectedBy();
    }

    /** 로그 한 칸 — 질문마다 확률(또는 거부)과, 차단이면 막은 질문({@link Verdict#describe()}와 같은 모양). */
    public String describe() {
      return new Verdict(questions).describe();
    }

    /**
     * 한 질문의 확률 — 저장 경로가 통과한 판정의 점수를 꺼내는 자리다.
     *
     * <p>통과한 판정은 세 질문 모두 확률이 있다(거부는 차단이라 통과에 오지 않는다). 그래서 없으면 값을 꾸미지 않고 터진다.
     *
     * @param question 질문 이름({@value #INAPPROPRIATE_QUESTION}·{@value #POLITICAL_QUESTION}·{@value
     *     #IMPERSONATION_QUESTION})
     * @throws IllegalStateException 그 질문의 판정이 없거나(꺼짐·불가·묻지 않은 이름) 확률이 없을 때(거부)
     */
    public double probabilityOf(String question) {
      return questions.stream()
          .filter(verdict -> verdict.question().equals(question))
          .map(QuestionVerdict::probability)
          .filter(Objects::nonNull)
          .findFirst()
          .orElseThrow(
              () ->
                  new IllegalStateException(
                      "확률이 없는 질문이다: question=%s, outcome=%s".formatted(question, outcome)));
    }
  }

  /**
   * 호출 한 번의 기록 재료. 판정했으면 {@code verdict}가, 못 했으면 {@code cause}가 있다. 응답은 받은 데까지만 있다.
   *
   * @param input 모델에 보낸 입력 문자열({@link #inputOf})
   * @param uid 계정의 대외 식별자. 없으면 {@code null}
   * @param origin 호출 출처 — 메타 {@code origin}. 저장 경로는 {@code null}
   * @param thresholds 이 호출이 쓴 기준값 묶음 — 메타 {@code thresholds}·{@code thresholdSources}
   */
  private record Attempt(
      String input,
      UUID uid,
      String origin,
      Instant start,
      Instant end,
      DecisionResponse response,
      Verdict verdict,
      String cause,
      NicknameAiThresholds.Snapshot thresholds) {}

  /** 판정 실패의 원인 종류를 {@link #assess}까지 나른다. 흐름 제어용이라 스택을 만들지 않는다. */
  private static final class JudgeFailure extends RuntimeException {

    @Serial private static final long serialVersionUID = 1L;

    private final String reason;

    JudgeFailure(String reason) {
      super(reason, null, false, false);
      this.reason = reason;
    }
  }
}
