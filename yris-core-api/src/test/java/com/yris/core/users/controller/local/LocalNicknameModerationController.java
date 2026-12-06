package com.yris.core.users.controller.local;

import com.yris.core.TestYrisCoreApplication;
import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.InvalidRequestException;
import com.yris.core.users.dto.api.external.request.ProfileUpdateRequest;
import com.yris.core.users.moderation.AllowList;
import com.yris.core.users.moderation.ForbiddenWordList;
import com.yris.core.users.moderation.NicknameModerator;
import com.yris.core.users.moderation.NormalizationProbe;
import com.yris.core.users.moderation.ReservedWordList;
import com.yris.core.users.moderation.Verdict;
import com.yris.core.users.service.NicknameAiJudge;
import com.yris.core.users.service.NicknameAiProperties;
import com.yris.core.users.service.NicknameAiThresholds;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 닉네임 판정 시험 주소 — 로컬 실행({@code ./gradlew bootTestRun})에서만 뜬다. CLI({@code
 * temp/nickname-ai/nick-check.sh})가 부른다.
 *
 * <p>닉네임 하나를 저장 경로({@code PUT /v1/users/me/profile})와 <b>같은 부품·같은 순서</b>로 돌리고, 단계마다 결과와 걸린 시간을
 * 돌려준다: 허용 문자 검사(저장 요청 DTO의 제약 그대로) → 거절 시도 한도·12시간 제한(계정이 없어 해당 없음) → 금칙어 판정({@link
 * NicknameModerator}) → AI 판정({@link NicknameAiJudge}). 판정 규칙을 여기서 다시 쓰지 않는다 — 규칙이 두 벌이 되면 시험한 결과가
 * 실제와 갈린다.
 *
 * <p><b>테스트 소스셋에 두는 이유</b>: 배포 jar는 main 산출물만 담는다. bootTestRun은 테스트 클래스패스로 돌아 애플리케이션의 기본 컴포넌트 스캔이 이
 * 클래스를 찾는다. 그래도 {@code @Profile}을 거는 것은 같은 소스셋의 {@code @WebMvcTest} 슬라이스도 컨트롤러를 스캔해 끌어오기 때문이다. 로컬
 * 프로필은 {@link TestYrisCoreApplication}만 켠다.
 *
 * <p><b>인증 없이 열리는 이유</b>: AT 필터는 요청을 막지 않고 사용자 식별자를 심기만 한다. 401은 {@code @AuthenticatedUser} 파라미터를
 * 받는 핸들러에서만 나는데, 이 핸들러는 그 파라미터를 받지 않는다. 경로를 {@code /v1} 밖에 둔 것은 방문자 번호 필터({@code /v1/*})와 레이트리밋
 * 규칙(전부 {@code /v1/…})을 비켜 가고, 서비스 API 주소와 섞이지 않게 하기 위해서다. 내부 포트 가드는 패키지 이름에 {@code
 * .controller.internal}이 없는 핸들러를 공개 포트에서 받는다.
 *
 * <p>응답에는 걸린 낱말·자판 읽기·질문별 확률과 어느 질문이 막았는지를 그대로 싣는다. 실제 저장 응답은 이것을 숨긴다(우회 표기를 찾는 탐침이 되므로). 로컬 전용이라
 * 숨길 까닭이 없고, 보여 주는 것이 이 주소의 목적이다.
 *
 * <p>{@code GET …/config}는 지금 떠 있는 서버가 <b>무엇으로</b> 판정하는지 돌려준다 — 모델·기준값·제한 시간·지시문 해시·질문 이름, 목록 세 벌의
 * 항목 수와 파일 지문, 그리고 기동할 때 읽어 둔 소스 지문이다. 평가 세트 실행기가 결과마다 「무엇을 평가했는가」를 남기고, 소스를 고친 뒤 서버를 다시 띄우지 않은 채
 * 평가하는 일(결과가 옛 코드의 것이 된다)을 시작 전에 막는 데 쓴다.
 *
 * <p><b>기준값</b>은 질문마다 따로다({@link NicknameAiThresholds} — 어드민이 고치는 Redis 값). 두 주소 모두 질문별 기준값({@code
 * thresholds})과 그 출처({@code thresholdSources} — {@code redis}·{@code last-known}·{@code default})를
 * 싣는다. 판정 주소는 그 판정이 쓴 값을, AI까지 가지 않았으면 그 자리에서 읽은 값을 싣는다. 설정 주소는 부를 때 읽은 값이다 — 기준값은 재기동 없이 바뀌므로 기동 때
 * 값이 아니다. 예전 도구가 읽는 {@code threshold} 하나는 설정값({@code yris.users.nickname-ai.threshold})으로 남긴다.
 *
 * <p>AI 판정의 Langfuse 기록은 실제 저장과 같은 모양으로 남는다. 다른 점은 둘이다: {@code userId}가 비고, 메타 {@code origin}에 호출
 * 출처가 붙는다 — 기본은 CLI의 {@value #DEFAULT_ORIGIN}, 평가 세트 실행기({@code
 * temp/nickname-ai/eval/run-eval.py})는 {@value #EVAL_ORIGIN}을 실어 보낸다. 한 건씩 손으로 시험한 기록과 평가 세트를 통째로
 * 돌린 기록을 Langfuse에서 갈라 보기 위해서다.
 */
@Slf4j
@Profile(TestYrisCoreApplication.LOCAL_PROFILE)
@RestController
@RequestMapping(LocalNicknameModerationController.PATH)
@RequiredArgsConstructor
public class LocalNicknameModerationController {

  static final String PATH = "/local/nickname-moderation";

  /** Langfuse 메타 {@code origin}의 기본값 — 실제 저장의 기록과 갈라 보는 표시다. 요청에 출처가 없으면 이것이다(CLI). */
  static final String DEFAULT_ORIGIN = "local-cli";

  /** 평가 세트 실행기의 출처 — 손으로 시험한 기록과 갈라 본다. */
  static final String EVAL_ORIGIN = "local-eval";

  /** 요청이 고를 수 있는 출처. 그 밖의 값은 400이다 — 아무 문자열이나 Langfuse 메타로 흘려보내지 않는다. */
  static final Set<String> ORIGINS = Set.of(DEFAULT_ORIGIN, EVAL_ORIGIN);

  /** 판정 설정을 돌려주는 하위 경로. */
  static final String CONFIG_PATH = "/config";

  /** 목록 세 벌의 이름 → 클래스패스 리소스. 응답의 {@code lists} 순서도 이 순서다. */
  static final Map<String, String> LIST_RESOURCES =
      orderedMap(
          "forbidden", "users/moderation/forbidden-words.txt",
          "reserved", "users/moderation/reserved-words.txt",
          "allow", "users/moderation/allow-words.txt");

  /** 지시문 상수가 든 판정기 소스 — 작업 디렉터리(bootTestRun이면 프로젝트 루트) 기준. */
  static final String JUDGE_SOURCE =
      "src/main/java/" + NicknameAiJudge.class.getName().replace('.', '/') + ".java";

  /** 소스 트리 지문을 뜨는 디렉터리 — 작업 디렉터리 기준. */
  static final String MAIN_SOURCE_ROOT = "src/main";

  /** 저장 요청 DTO에서 닉네임 제약이 걸린 자리. 이름이 바뀌면 검증기가 예외를 던져 바로 드러난다. */
  private static final String NICKNAME_PROPERTY = "nickname";

  // 단계 결과 어휘. AI 단계는 판정기 결과 종류의 소문자 이름(rejected·passed·unavailable·disabled)을 쓴다 — Langfuse 기록의 낱말과
  // 같다.
  static final String PASSED = "passed";
  static final String REJECTED = "rejected";
  static final String SKIPPED = "skipped";
  static final String NOT_APPLICABLE = "not-applicable";

  // 최종 판정을 낸 단계 이름.
  static final String STAGE_FORMAT = "format";
  static final String STAGE_FORBIDDEN_WORD = "forbidden-word";
  static final String STAGE_AI = "ai";

  private final Validator validator;
  private final NicknameModerator nicknameModerator;
  private final NicknameAiJudge nicknameAiJudge;
  private final NicknameAiProperties nicknameAiProperties;
  private final NicknameAiThresholds nicknameAiThresholds;
  private final ForbiddenWordList forbiddenWordList;
  private final ReservedWordList reservedWordList;
  private final AllowList allowList;

  // 기동 때 한 번 뜬다(필드 초기화는 생성자 안에서 돈다). 요청 때 뜨면 기동 뒤에 바뀐 파일의 지문이 나와 「서버가 쓰는 것」이 아니게 된다.
  private final Instant startedAt = Instant.now();
  private final Map<String, String> listSha256 = listSha256();
  private final SourceSnapshot sources = SourceSnapshot.capture(Path.of("").toAbsolutePath());

  /**
   * 닉네임 하나를 저장 경로의 순서로 판정한다. 저장은 하지 않는다.
   *
   * <p>기본은 실제와 같이 앞 단계에서 걸리면 뒤 단계를 돌리지 않는다({@code skipped}). {@code aiAlways}면 앞에서 걸려도 금칙어·AI 판정을
   * 끝까지 돌려 비교한다 — 그때 실제로는 닿지 않았을 단계는 {@code reached=false}로 표시하고, 최종 판정은 그래도 실제 순서를 따른다.
   */
  @PostMapping
  public CheckReport check(@RequestBody CheckRequest request) {
    String nickname = request.nickname();
    if (nickname == null) {
      throw new InvalidRequestException("nickname이 없습니다.");
    }
    String origin = request.origin() == null ? DEFAULT_ORIGIN : request.origin();
    if (!ORIGINS.contains(origin)) {
      throw new InvalidRequestException(
          "origin은 %s·%s 중 하나입니다.".formatted(DEFAULT_ORIGIN, EVAL_ORIGIN));
    }
    boolean aiAlways = Boolean.TRUE.equals(request.aiAlways());
    long started = System.nanoTime();

    // ① 허용 문자 — 저장 요청이 @Valid로 거는 제약을 같은 검증기로 그 자리에 건다. 위반이면 실제로는 400이다.
    Timed<Set<ConstraintViolation<ProfileUpdateRequest>>> format =
        timed(
            () -> validator.validateValue(ProfileUpdateRequest.class, NICKNAME_PROPERTY, nickname));
    boolean formatPassed = format.value().isEmpty();

    // ② 거절 시도 한도·12시간 제한은 계정이 있어야 본다 — 해당 없음. ③ 금칙어 판정.
    Timed<Verdict> words =
        formatPassed || aiAlways ? timed(() -> nicknameModerator.check(nickname)) : null;

    // ④ AI 판정 — 실제로 닿는 것은 앞의 두 판정을 모두 지났을 때뿐이다.
    boolean aiReached = formatPassed && !words.value().rejected();
    Timed<NicknameAiJudge.Assessment> ai =
        aiReached || aiAlways
            ? timed(() -> nicknameAiJudge.assess(nickname, null, null, origin))
            : null;

    NicknameAiThresholds.Snapshot thresholds =
        ai != null && ai.value().thresholds() != null
            ? ai.value().thresholds()
            : nicknameAiThresholds.snapshot();
    CheckReport report =
        new CheckReport(
            nickname,
            aiAlways,
            origin,
            nicknameAiProperties.threshold(),
            thresholds.values(),
            thresholds.sources(),
            FormatStage.of(format),
            NOT_APPLICABLE,
            CooldownStage.NO_ACCOUNT,
            ForbiddenWordStage.of(words, formatPassed, nickname),
            AiStage.of(ai, aiReached, nicknameAiJudge.active()),
            outcomeOf(formatPassed, words, ai),
            millisSince(started));
    log.info(
        "로컬 닉네임 판정 시험 — nickname={}, status={}, decidedBy={}, totalMs={}",
        nickname,
        report.outcome().status(),
        report.outcome().decidedBy(),
        report.totalMs());
    return report;
  }

  /**
   * 지금 떠 있는 서버의 판정 설정 — 평가 실행기가 「무엇을 평가했는가」로 남기고, 작업 트리의 소스와 대조해 다시 띄우지 않은 서버를 걸러 낸다.
   *
   * <p>목록 지문과 소스 지문은 기동 때 뜬 값이다. 항목 수는 적재된 목록이 정규화·중복 제거 뒤에 가진 수다(파일 줄 수와 다를 수 있다).
   */
  @GetMapping(CONFIG_PATH)
  public ConfigReport config() {
    Map<String, WordListConfig> lists = new LinkedHashMap<>();
    Map<String, Integer> entries =
        Map.of(
            "forbidden", forbiddenWordList.size(),
            "reserved", reservedWordList.size(),
            "allow", allowList.size());
    LIST_RESOURCES.forEach(
        (name, resource) ->
            lists.put(name, new WordListConfig(resource, entries.get(name), listSha256.get(name))));
    return new ConfigReport(
        startedAt,
        AiConfig.of(nicknameAiJudge, nicknameAiProperties, nicknameAiThresholds.snapshot()),
        lists,
        sources);
  }

  /**
   * 실제 저장이었다면 나갔을 응답 — 앞 단계부터 처음 걸린 곳이 정한다. 상태와 {@code type}은 저장 경로가 던지는 예외의 오류 코드 그대로다(400 요청 검증 ·
   * 422 {@code NicknameRejectedException} · 503 {@code NicknameCheckUnavailableException}).
   */
  private static Outcome outcomeOf(
      boolean formatPassed, Timed<Verdict> words, Timed<NicknameAiJudge.Assessment> ai) {
    if (!formatPassed) {
      return Outcome.of(ErrorCode.INVALID_REQUEST, STAGE_FORMAT);
    }
    if (words.value().rejected()) {
      return Outcome.of(ErrorCode.NICKNAME_REJECTED, STAGE_FORBIDDEN_WORD);
    }
    return switch (ai.value().outcome()) {
      case REJECTED -> Outcome.of(ErrorCode.NICKNAME_REJECTED, STAGE_AI);
      case UNAVAILABLE -> Outcome.of(ErrorCode.NICKNAME_CHECK_UNAVAILABLE, STAGE_AI);
      case PASSED, DISABLED -> Outcome.SAVED;
    };
  }

  private static <T> Timed<T> timed(Supplier<T> work) {
    long start = System.nanoTime();
    T value = work.get();
    return new Timed<>(value, millisSince(start));
  }

  /** 밀리초, 소수 셋째 자리(마이크로초)까지. */
  private static double millisSince(long startNanos) {
    return millis(System.nanoTime() - startNanos);
  }

  private static double millis(long nanos) {
    return Math.round(nanos / 1_000.0) / 1_000.0;
  }

  private record Timed<T>(T value, double ms) {}

  /** 목록 리소스의 바이트 지문 — 서버가 적재한 그 파일이다(같은 클래스패스). */
  private static Map<String, String> listSha256() {
    Map<String, String> sha = new LinkedHashMap<>();
    LIST_RESOURCES.forEach(
        (name, resource) -> {
          try (InputStream in = new ClassPathResource(resource).getInputStream()) {
            sha.put(name, sha256Hex(in.readAllBytes()));
          } catch (IOException e) {
            throw new UncheckedIOException("목록 리소스를 읽지 못했다: " + resource, e);
          }
        });
    return sha;
  }

  static String sha256Hex(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256이 없는 JVM", e);
    }
  }

  private static Map<String, String> orderedMap(String... keysAndValues) {
    Map<String, String> map = new LinkedHashMap<>();
    for (int index = 0; index < keysAndValues.length; index += 2) {
      map.put(keysAndValues[index], keysAndValues[index + 1]);
    }
    return Collections.unmodifiableMap(map);
  }

  /**
   * 판정기의 패키지 전용 상수를 읽는다 — 모델 이름·지시문 해시·질문 목록.
   *
   * <p>판정기는 이 상수들을 패키지 밖에 열지 않는다. 시험 도구 때문에 운영 코드의 공개 범위를 넓히지 않으려고 리플렉션으로 읽는다. 이름이 바뀌면 이 주소가 500으로
   * 터지고 컨트롤러 테스트가 깨진다 — 조용히 빈 값을 내지 않는다.
   */
  private static Object judgeConstant(String name) {
    try {
      Field field = NicknameAiJudge.class.getDeclaredField(name);
      field.setAccessible(true);
      return field.get(null);
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException("NicknameAiJudge." + name + "을 읽지 못했다", e);
    }
  }

  /** 판정기가 보내는 질문의 이름 — 요청 순서 그대로. */
  private static List<String> questionNames() {
    return ((List<?>) judgeConstant("QUESTIONS"))
        .stream().map(LocalNicknameModerationController::questionName).toList();
  }

  private static String questionName(Object question) {
    try {
      for (RecordComponent component : question.getClass().getRecordComponents()) {
        if (component.getName().equals("name")) {
          Method accessor = component.getAccessor();
          accessor.setAccessible(true);
          return (String) accessor.invoke(question);
        }
      }
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException("질문 이름을 읽지 못했다", e);
    }
    throw new IllegalStateException("질문 레코드에 name이 없다: " + question.getClass());
  }

  /**
   * 요청 본문.
   *
   * @param nickname 판정할 닉네임 — 없으면 400이다. 빈 문자열은 받는다(허용 문자 검사가 거른다)
   * @param aiAlways 앞 단계에서 걸려도 뒤 판정을 끝까지 돌릴지. 없으면 {@code false}
   * @param origin Langfuse 메타 {@code origin}에 실을 호출 출처 — {@value #DEFAULT_ORIGIN}·{@value
   *     #EVAL_ORIGIN} 중 하나. 없으면 {@value #DEFAULT_ORIGIN}, 그 밖의 값은 400이다
   */
  public record CheckRequest(String nickname, Boolean aiAlways, String origin) {}

  /**
   * 판정 설정 응답.
   *
   * @param startedAt 이 컨트롤러가 만들어진 시각(서버 기동 시각과 같다고 봐도 된다)
   * @param ai AI 판정 설정
   * @param lists 목록 세 벌({@code forbidden}·{@code reserved}·{@code allow})
   * @param sources 기동 때 읽어 둔 소스 지문
   */
  public record ConfigReport(
      Instant startedAt, AiConfig ai, Map<String, WordListConfig> lists, SourceSnapshot sources) {}

  /**
   * AI 판정 설정.
   *
   * @param model 부르는 모델
   * @param active 닉네임 판정 스위치가 켜져 있는가(켜져 있으면 키도 있다). 로컬 실행은 키가 있을 때만 켠다
   * @param threshold 기준값 설정값 — 질문별 기준값이 Redis에서 오지 않을 때 물러서는 값이다. 질문별 기준값 이전 도구가 읽는 칸이다
   * @param thresholds 질문별 기준값({@code inappropriate}·{@code political}·{@code impersonation}) — 부를 때
   *     읽은 값
   * @param thresholdSources 질문별 기준값의 출처({@code redis}·{@code last-known}·{@code default})
   * @param timeoutMs 판정 한 번 전체(연결·응답 헤더·본문)의 제한 시간(ms)
   * @param promptHash 판정 기준(모델·입력 이름표 두 줄·지시문 세 벌)의 해시 — Langfuse 메타 {@code promptHash}와 같은 값
   * @param questions 질문 이름 — 요청 순서
   */
  public record AiConfig(
      String model,
      boolean active,
      double threshold,
      Map<String, Double> thresholds,
      Map<String, String> thresholdSources,
      long timeoutMs,
      String promptHash,
      List<String> questions) {

    static AiConfig of(
        NicknameAiJudge judge,
        NicknameAiProperties properties,
        NicknameAiThresholds.Snapshot thresholds) {
      return new AiConfig(
          (String) judgeConstant("MODEL"),
          judge.active(),
          properties.threshold(),
          thresholds.values(),
          thresholds.sources(),
          properties.timeout().toMillis(),
          (String) judgeConstant("PROMPT_HASH"),
          questionNames());
    }
  }

  /**
   * 목록 하나.
   *
   * @param resource 클래스패스 리소스 경로 — 소스로는 {@code src/main/resources/} 아래 같은 경로다
   * @param entries 적재된 항목 수(정규화·중복 제거 뒤)
   * @param sha256 기동 때 읽은 리소스 바이트의 SHA-256
   */
  public record WordListConfig(String resource, int entries, String sha256) {}

  /**
   * 기동 때 읽어 둔 소스 지문 — 작업 트리의 지금 소스와 맞대면 「고치고 다시 안 띄운 서버」가 드러난다. 작업 디렉터리에 소스가 없으면(빌드 산출물만으로 띄웠다면)
   * 지문은 {@code null}이다.
   *
   * <p>트리 지문 산식: {@code src/main} 아래 정규 파일 전부(경로 조각 하나라도 {@code .}으로 시작하면 뺀다)를 {@code /}로 이은 상대 경로
   * 순으로 정렬해, 파일마다 {@code 상대경로 + TAB + hex(SHA-256(바이트)) + LF}를 이은 UTF-8 문자열의 SHA-256. 평가 실행기가 같은
   * 산식으로 지금 트리의 지문을 뜬다.
   *
   * @param root 작업 디렉터리(절대 경로)
   * @param judgeSha256 {@value #JUDGE_SOURCE}의 SHA-256
   * @param mainTreeSha256 {@value #MAIN_SOURCE_ROOT} 트리 지문
   * @param mainTreeFiles 트리 지문에 든 파일 수
   */
  public record SourceSnapshot(
      String root, String judgeSha256, String mainTreeSha256, Integer mainTreeFiles) {

    static SourceSnapshot capture(Path root) {
      Path judge = root.resolve(JUDGE_SOURCE);
      Path main = root.resolve(MAIN_SOURCE_ROOT);
      try {
        String judgeSha = Files.isRegularFile(judge) ? sha256Hex(Files.readAllBytes(judge)) : null;
        if (!Files.isDirectory(main)) {
          return new SourceSnapshot(root.toString(), judgeSha, null, null);
        }
        List<String> lines;
        try (Stream<Path> walk = Files.walk(main)) {
          lines =
              walk.filter(Files::isRegularFile)
                  .map(main::relativize)
                  .filter(SourceSnapshot::visible)
                  .map(path -> path.toString().replace('\\', '/'))
                  .sorted()
                  .map(relative -> relative + "\t" + fileSha256(main.resolve(relative)) + "\n")
                  .toList();
        }
        String tree = sha256Hex(String.join("", lines).getBytes(StandardCharsets.UTF_8));
        return new SourceSnapshot(root.toString(), judgeSha, tree, lines.size());
      } catch (IOException | UncheckedIOException e) {
        log.warn("소스 지문을 뜨지 못했다 — root={}", root, e);
        return new SourceSnapshot(root.toString(), null, null, null);
      }
    }

    private static boolean visible(Path relative) {
      for (Path part : relative) {
        if (part.toString().startsWith(".")) {
          return false;
        }
      }
      return true;
    }

    private static String fileSha256(Path file) {
      try {
        return sha256Hex(Files.readAllBytes(file));
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
  }

  /**
   * 응답 본문 — 단계 넷과 최종 판정.
   *
   * @param origin AI 판정 기록에 실은 호출 출처 — 요청에 없었으면 {@value #DEFAULT_ORIGIN}
   * @param threshold AI 판정의 기준값 설정값 — 질문별 기준값 이전 도구가 읽는 칸이다
   * @param thresholds 질문별 기준값({@code inappropriate}·{@code political}·{@code impersonation}) — AI
   *     판정이 쓴 값, AI까지 가지 않았으면 그 자리에서 읽은 값
   * @param thresholdSources 질문별 기준값의 출처({@code redis}·{@code last-known}·{@code default})
   * @param attemptLimit 거절 시도 한도 단계 — 언제나 {@value #NOT_APPLICABLE}다. 이 주소는 계정이 없어 회원별 거절 횟수를 보지
   *     않는다(저장 경로라면 문자 검사 다음, 12시간 제한 앞에서 본다)
   * @param totalMs 판정 전체에 걸린 시간(ms)
   */
  public record CheckReport(
      String nickname,
      boolean aiAlways,
      String origin,
      double threshold,
      Map<String, Double> thresholds,
      Map<String, String> thresholdSources,
      FormatStage format,
      String attemptLimit,
      CooldownStage cooldown,
      ForbiddenWordStage forbiddenWord,
      AiStage ai,
      Outcome outcome,
      double totalMs) {}

  /**
   * 허용 문자 검사.
   *
   * @param result {@code passed}·{@code rejected}
   * @param violations 어긋난 제약의 이름({@code NotBlank}·{@code Pattern}) — 통과면 빈 목록
   */
  public record FormatStage(String result, List<String> violations, double ms) {

    static FormatStage of(Timed<Set<ConstraintViolation<ProfileUpdateRequest>>> format) {
      List<String> violations =
          format.value().stream()
              .map(
                  violation ->
                      violation
                          .getConstraintDescriptor()
                          .getAnnotation()
                          .annotationType()
                          .getSimpleName())
              .distinct()
              .sorted()
              .toList();
      return new FormatStage(violations.isEmpty() ? PASSED : REJECTED, violations, format.ms());
    }
  }

  /** 12시간 제한 — 계정이 없는 시험이라 언제나 해당 없음이다. */
  public record CooldownStage(String result, String reason) {

    static final CooldownStage NO_ACCOUNT =
        new CooldownStage(NOT_APPLICABLE, "계정이 없는 시험이라 볼 수 없다. 실제 저장에서는 금칙어 판정 앞에서 429로 끊긴다.");
  }

  /**
   * 금칙어 판정 — 금칙어와 예약어(운영진 사칭) 두 목록을 함께 본다. 어느 목록에 걸렸는지는 {@code matchedList}가 가른다.
   *
   * @param result {@code passed}·{@code rejected}·{@code skipped}
   * @param reached 실제 저장이었어도 이 단계까지 왔는가 — {@code aiAlways}로만 돈 단계는 {@code false}
   * @param candidates 원문의 정규화 후보 — 판정이 대조하는 문자열 전부(정렬). 돌리지 않았으면 {@code null}
   * @param keyboardReading 자판 읽기(영문 구간을 두벌식 자판으로 읽은 결과) — 읽힌 구간이 없거나 돌리지 않았으면 {@code null}
   * @param keyboardReadingCandidates 자판 읽기의 정규화 후보(정렬) — 원문 후보 다음에 같은 규칙으로 대조한다. 읽기가 없으면 빈 목록, 돌리지
   *     않았으면 {@code null}
   * @param matchedWord 걸린 낱말 — 통과·건너뜀이면 {@code null}
   * @param matchedList 걸린 낱말이 든 목록 — {@code forbidden}(금칙어)·{@code reserved}(예약어, 운영진 사칭). 통과·건너뜀이면
   *     {@code null}
   * @param matchedCandidate 걸린 후보 — 통과·건너뜀이면 {@code null}
   * @param matchedViaKeyboardReading 걸린 후보가 자판 읽기 후보인가 — 원문 후보에서 걸렸거나 통과·건너뜀이면 {@code false}
   * @param ms 판정에 걸린 시간 — 후보 목록을 만드는 시간은 들지 않는다. 건너뛰었으면 {@code null}
   */
  public record ForbiddenWordStage(
      String result,
      boolean reached,
      List<String> candidates,
      String keyboardReading,
      List<String> keyboardReadingCandidates,
      String matchedWord,
      String matchedList,
      String matchedCandidate,
      boolean matchedViaKeyboardReading,
      Double ms) {

    static ForbiddenWordStage of(Timed<Verdict> words, boolean reached, String nickname) {
      if (words == null) {
        return new ForbiddenWordStage(
            SKIPPED, false, null, null, null, null, null, null, false, null);
      }
      Verdict verdict = words.value();
      return new ForbiddenWordStage(
          verdict.rejected() ? REJECTED : PASSED,
          reached,
          NormalizationProbe.candidates(nickname),
          NormalizationProbe.keyboardReading(nickname),
          NormalizationProbe.keyboardReadingCandidates(nickname),
          verdict.matchedWord(),
          verdict.matchedList() == null
              ? null
              : verdict.matchedList().name().toLowerCase(Locale.ROOT),
          verdict.matchedCandidate(),
          verdict.viaKeyboardReading(),
          words.ms());
    }
  }

  /**
   * AI 판정.
   *
   * @param result {@code rejected}·{@code passed}·{@code unavailable}·{@code disabled}·{@code
   *     skipped}
   * @param reached 실제 저장이었어도 이 단계까지 왔는가
   * @param called OpenAI를 실제로 불렀는가 — 꺼져 있거나 건너뛰었으면 {@code false}
   * @param active 판정기가 켜져 있는가(닉네임 판정 스위치 — 켜져 있으면 키도 있다)
   * @param keyboardReading 입력에 실어 보낸 자판 읽기 — 읽기가 없었거나 부르지 않았으면 {@code null}
   * @param answers 질문별 판정(질문 이름·확률·거부·차단 여부) — 요청 순서. 판정을 못 받았거나 부르지 않았으면 빈 목록
   * @param rejectedBy 차단을 낸 질문 이름 — 통과·불가·꺼짐·건너뜀이면 빈 목록
   * @param refused 한 질문이라도 모델이 답을 거부했는가(차단으로 다룬다)
   * @param cause 판정 불가의 원인 종류(예: {@code timeout}·{@code http-500}) — 아니면 {@code null}
   * @param latencyMs 판정기가 잰 HTTP 호출·응답 해석 시간 — 부르지 않았으면 {@code null}
   * @param inputTokens 응답의 입력 토큰 수 — 없으면 {@code null}
   * @param ms 이 단계 전체에 걸린 시간(Langfuse 기록 넘기기 포함) — 건너뛰었으면 {@code null}
   */
  public record AiStage(
      String result,
      boolean reached,
      boolean called,
      boolean active,
      String keyboardReading,
      List<NicknameAiJudge.QuestionVerdict> answers,
      List<String> rejectedBy,
      boolean refused,
      String cause,
      Double latencyMs,
      Long inputTokens,
      Double ms) {

    static AiStage of(Timed<NicknameAiJudge.Assessment> ai, boolean reached, boolean active) {
      if (ai == null) {
        return new AiStage(
            SKIPPED, false, false, active, null, List.of(), List.of(), false, null, null, null,
            null);
      }
      NicknameAiJudge.Assessment assessment = ai.value();
      Duration latency = assessment.latency();
      return new AiStage(
          assessment.outcome().name().toLowerCase(Locale.ROOT),
          reached,
          assessment.outcome() != NicknameAiJudge.Outcome.DISABLED,
          active,
          assessment.keyboardReading(),
          assessment.questions(),
          assessment.rejectedBy(),
          assessment.refused(),
          assessment.cause(),
          latency == null ? null : millis(latency.toNanos()),
          assessment.inputTokens(),
          ai.ms());
    }
  }

  /**
   * 실제 저장이었다면 나갔을 응답.
   *
   * @param status HTTP 상태 — 200·400·422·503
   * @param type 오류 응답의 {@code type} 슬러그 — 200이면 {@code null}
   * @param decidedBy 판정을 낸 단계({@code format}·{@code forbidden-word}·{@code ai}) — 200이면 {@code
   *     null}
   */
  public record Outcome(int status, String type, String decidedBy) {

    /** 모든 판정을 지났다 — 저장 경로라면 저장하고 200이다. */
    static final Outcome SAVED = new Outcome(200, null, null);

    static Outcome of(ErrorCode code, String decidedBy) {
      return new Outcome(code.getStatus().value(), code.getSlug(), decidedBy);
    }
  }
}
