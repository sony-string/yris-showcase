package com.yris.core.users.controller.local;

import static com.yris.core.progress.AuthenticatedRequestConfig.HEADER;
import static com.yris.core.progress.AuthenticatedRequestConfig.USER_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import com.yris.core.TestYrisCoreApplication;
import com.yris.core.common.Gender;
import com.yris.core.progress.AuthenticatedRequestConfig;
import com.yris.core.users.controller.external.UserProfileController;
import com.yris.core.users.dto.interdomain.result.ProfileSaveResult;
import com.yris.core.users.moderation.AllowList;
import com.yris.core.users.moderation.ForbiddenWordList;
import com.yris.core.users.moderation.NicknameModerator;
import com.yris.core.users.moderation.ReservedWordList;
import com.yris.core.users.moderation.Verdict;
import com.yris.core.users.service.NicknameAiJudge;
import com.yris.core.users.service.NicknameAiJudge.Assessment;
import com.yris.core.users.service.NicknameAiJudge.Outcome;
import com.yris.core.users.service.NicknameAiJudge.QuestionVerdict;
import com.yris.core.users.service.NicknameAiProperties;
import com.yris.core.users.service.NicknameAiThresholds;
import com.yris.core.users.service.NicknameAiThresholds.Snapshot;
import com.yris.core.users.service.NicknameAiThresholds.Source;
import com.yris.core.users.service.NicknameAiThresholds.Threshold;
import com.yris.core.users.service.UserProfileService;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 로컬 닉네임 판정 시험 주소 — 단계 순서, 앞에서 걸렸을 때의 건너뜀과 {@code aiAlways}, 최종 판정 매핑, 허용 문자 검사가 저장 요청과 같은 규칙인지.
 *
 * <p>금칙어 판정기와 AI 판정기는 mock이다. 두 판정의 규칙은 각자의 테스트가 보고, 여기서는 이 주소가 그것들을 <b>어떤 순서로 부르고 결과를 어떻게
 * 옮기는지</b>만 본다. 허용 문자 검사는 진짜 검증기로 돈다 — 저장 요청 DTO의 제약을 그대로 쓰는지가 이 주소의 약속이라서다. 그래서 저장 컨트롤러를 같은 슬라이스에
 * 올려 같은 닉네임을 두 주소에 넣고 400 여부를 맞대 본다.
 *
 * <p>설정 주소({@code GET …/config})는 진짜 목록 세 벌을 올려 본다 — 항목 수와 지문이 서버가 적재한 그 파일의 것인지가 약속이라서다. AI 설정은
 * 슬라이스가 설정 바인딩을 돌지 않아 아래 테스트 설정이 값을 준다.
 */
@WebMvcTest({LocalNicknameModerationController.class, UserProfileController.class})
@ActiveProfiles(TestYrisCoreApplication.LOCAL_PROFILE)
@Import({
  AuthenticatedRequestConfig.class,
  LocalNicknameModerationControllerTest.AiPropertiesConfig.class,
  ForbiddenWordList.class,
  ReservedWordList.class,
  AllowList.class
})
class LocalNicknameModerationControllerTest {

  /** AI 설정 — 슬라이스는 {@code @ConfigurationPropertiesScan}을 돌지 않는다. 제한 시간은 기본값과 다르게 둬 설정에서 읽는지 본다. */
  @TestConfiguration
  static class AiPropertiesConfig {

    @Bean
    NicknameAiProperties nicknameAiProperties() {
      return new NicknameAiProperties(true, "test-key", null, 0.7, Duration.ofMillis(2500));
    }
  }

  private static final String INAPPROPRIATE = NicknameAiJudge.INAPPROPRIATE_QUESTION;
  private static final String POLITICAL = NicknameAiJudge.POLITICAL_QUESTION;
  private static final String IMPERSONATION = NicknameAiJudge.IMPERSONATION_QUESTION;

  /** AI 판정이 쓴 기준값 — 출처가 셋 다 달라 응답이 칸마다 옮기는지 보인다. */
  private static final Snapshot JUDGED_THRESHOLDS =
      new Snapshot(
          new Threshold(0.65, Source.REDIS),
          new Threshold(0.5, Source.LAST_KNOWN),
          new Threshold(0.7, Source.DEFAULT));

  /** 시험 주소가 그 자리에서 읽는 기준값 — 판정이 쓴 값과 달라야 어느 쪽을 실었는지 갈린다. */
  private static final Snapshot FRESH_THRESHOLDS =
      new Snapshot(
          new Threshold(0.8, Source.REDIS),
          new Threshold(0.8, Source.REDIS),
          new Threshold(0.8, Source.REDIS));

  private static final Assessment AI_PASSED =
      new Assessment(
          Outcome.PASSED,
          null,
          List.of(
              new QuestionVerdict(INAPPROPRIATE, 0.12, false, false),
              new QuestionVerdict(POLITICAL, 0.03, false, false),
              new QuestionVerdict(IMPERSONATION, 0.02, false, false)),
          null,
          Duration.ofMillis(812),
          120L,
          JUDGED_THRESHOLDS);

  @Autowired private MockMvcTester mvc;

  @MockitoBean private NicknameModerator nicknameModerator;
  @MockitoBean private NicknameAiJudge nicknameAiJudge;
  @MockitoBean private NicknameAiThresholds nicknameAiThresholds;
  @MockitoBean private UserProfileService userProfileService;

  @BeforeEach
  void passEverything() {
    given(nicknameModerator.check(any())).willReturn(Verdict.passed());
    given(nicknameAiJudge.assess(any(), any(), any(), any())).willReturn(AI_PASSED);
    given(nicknameAiJudge.active()).willReturn(true);
    given(nicknameAiThresholds.snapshot()).willReturn(FRESH_THRESHOLDS);
  }

  @Nested
  @DisplayName("모두 통과")
  class AllPass {

    @Test
    @DisplayName("200이고 단계마다 결과·시간을, AI는 질문별 확률·지연·입력 토큰을 싣는다")
    void reportsEveryStage() {
      MvcTestResult result = check("아리스", false);

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.nickname").isEqualTo("아리스");
      assertThat(result).bodyJson().extractingPath("$.origin").isEqualTo("local-cli");
      assertThat(result).bodyJson().extractingPath("$.threshold").isEqualTo(0.7);
      assertThat(result).bodyJson().extractingPath("$.thresholds.inappropriate").isEqualTo(0.65);
      assertThat(result).bodyJson().extractingPath("$.thresholds.political").isEqualTo(0.5);
      assertThat(result).bodyJson().extractingPath("$.thresholds.impersonation").isEqualTo(0.7);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.thresholdSources.inappropriate")
          .isEqualTo("redis");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.thresholdSources.political")
          .isEqualTo("last-known");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.thresholdSources.impersonation")
          .isEqualTo("default");
      assertThat(result).bodyJson().extractingPath("$.format.result").isEqualTo("passed");
      assertThat(result).bodyJson().extractingPath("$.format.violations").asArray().isEmpty();
      // 계정이 없어 회원별 거절 횟수를 보지 않는다 — 평가 도구가 이 칸을 읽는다(SPEC-FDH-327-api §3.9).
      assertThat(result).bodyJson().extractingPath("$.attemptLimit").isEqualTo("not-applicable");
      assertThat(result).bodyJson().extractingPath("$.cooldown.result").isEqualTo("not-applicable");
      assertThat(result).bodyJson().extractingPath("$.forbiddenWord.result").isEqualTo("passed");
      assertThat(result).bodyJson().extractingPath("$.forbiddenWord.matchedList").isNull();
      assertThat(result).bodyJson().extractingPath("$.forbiddenWord.reached").isEqualTo(true);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.forbiddenWord.candidates")
          .asArray()
          .contains("아리스");
      assertThat(result).bodyJson().extractingPath("$.ai.result").isEqualTo("passed");
      assertThat(result).bodyJson().extractingPath("$.ai.called").isEqualTo(true);
      assertThat(result).bodyJson().extractingPath("$.ai.reached").isEqualTo(true);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.ai.answers[0].question")
          .isEqualTo("inappropriate_nickname");
      assertThat(result).bodyJson().extractingPath("$.ai.answers[0].probability").isEqualTo(0.12);
      assertThat(result).bodyJson().extractingPath("$.ai.answers[0].rejected").isEqualTo(false);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.ai.answers[1].question")
          .isEqualTo("political_nickname");
      assertThat(result).bodyJson().extractingPath("$.ai.answers[1].probability").isEqualTo(0.03);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.ai.answers[2].question")
          .isEqualTo("impersonation_nickname");
      assertThat(result).bodyJson().extractingPath("$.ai.answers[2].probability").isEqualTo(0.02);
      assertThat(result).bodyJson().extractingPath("$.ai.rejectedBy").asArray().isEmpty();
      assertThat(result).bodyJson().extractingPath("$.ai.refused").isEqualTo(false);
      assertThat(result).bodyJson().extractingPath("$.ai.keyboardReading").isNull();
      assertThat(result).bodyJson().extractingPath("$.ai.latencyMs").isEqualTo(812.0);
      assertThat(result).bodyJson().extractingPath("$.ai.inputTokens").isEqualTo(120);
      assertThat(result).bodyJson().extractingPath("$.outcome.status").isEqualTo(200);
      assertThat(result).bodyJson().extractingPath("$.outcome.type").isNull();
      assertThat(result).bodyJson().extractingPath("$.outcome.decidedBy").isNull();
      // 판정이 쓴 기준값을 싣는다 — 응답을 만들며 Redis를 다시 읽으면 판정과 다른 값이 실릴 수 있다.
      then(nicknameAiThresholds).shouldHaveNoInteractions();
      for (String path : List.of("$.format.ms", "$.forbiddenWord.ms", "$.ai.ms", "$.totalMs")) {
        assertThat(result).bodyJson().extractingPath(path).asNumber().isNotNull();
      }
    }

    @Test
    @DisplayName("금칙어 판정 → AI 판정 순서로 부르고, AI는 계정 없이 출처 local-cli로 부른다")
    void callsInSavePathOrder() {
      check("아리스", false);

      InOrder order = inOrder(nicknameModerator, nicknameAiJudge);
      order.verify(nicknameModerator).check("아리스");
      order.verify(nicknameAiJudge).assess("아리스", null, null, "local-cli");
    }

    @Test
    @DisplayName("인증 없이 열린다 — 사용자 헤더 없이도 200이다")
    void needsNoAuthentication() {
      assertThat(check("아리스", false)).hasStatusOk();
    }
  }

  @Nested
  @DisplayName("호출 출처")
  class Origin {

    @Test
    @DisplayName("local-eval을 주면 AI를 그 출처로 부르고 응답에도 싣는다")
    void passesEvalOrigin() {
      MvcTestResult result = checkWithOrigin("아리스", "\"local-eval\"");

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.origin").isEqualTo("local-eval");
      then(nicknameAiJudge).should().assess("아리스", null, null, "local-eval");
    }

    @Test
    @DisplayName("local-cli를 주면 기본과 같다")
    void acceptsCliOrigin() {
      assertThat(checkWithOrigin("아리스", "\"local-cli\""))
          .bodyJson()
          .extractingPath("$.origin")
          .isEqualTo("local-cli");
      then(nicknameAiJudge).should().assess("아리스", null, null, "local-cli");
    }

    @Test
    @DisplayName("null이면 기본 출처 local-cli다")
    void nullMeansDefault() {
      assertThat(checkWithOrigin("아리스", "null"))
          .bodyJson()
          .extractingPath("$.origin")
          .isEqualTo("local-cli");
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"\"prod\"", "\"\"", "\"LOCAL-EVAL\"", "\"local-eval \""})
    @DisplayName("허용 목록 밖의 출처는 400 invalid-request이고 아무 판정도 부르지 않는다")
    void rejectsUnknownOrigin(String origin) {
      MvcTestResult result = checkWithOrigin("아리스", origin);

      assertThat(result)
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      then(nicknameModerator).shouldHaveNoInteractions();
      then(nicknameAiJudge).should(never()).assess(any(), any(), any(), any());
    }
  }

  @Nested
  @DisplayName("판정 설정")
  class Config {

    @Test
    @DisplayName("모델·기준값·제한 시간·지시문 해시·질문 이름을 싣는다")
    void reportsAiConfig() {
      MvcTestResult result = config();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.ai.model").isEqualTo("gpt-6-luna");
      assertThat(result).bodyJson().extractingPath("$.ai.active").isEqualTo(true);
      assertThat(result).bodyJson().extractingPath("$.ai.threshold").isEqualTo(0.7);
      assertThat(result).bodyJson().extractingPath("$.ai.timeoutMs").isEqualTo(2500);
      assertThat(result).bodyJson().extractingPath("$.ai.thresholds.inappropriate").isEqualTo(0.8);
      assertThat(result).bodyJson().extractingPath("$.ai.thresholds.political").isEqualTo(0.8);
      assertThat(result).bodyJson().extractingPath("$.ai.thresholds.impersonation").isEqualTo(0.8);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.ai.thresholdSources.inappropriate")
          .isEqualTo("redis");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.ai.promptHash")
          .asString()
          .matches("[0-9a-f]{64}");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.ai.questions")
          .asArray()
          .containsExactly(INAPPROPRIATE, POLITICAL, IMPERSONATION);
      assertThat(result).bodyJson().extractingPath("$.startedAt").isNotNull();
    }

    @Test
    @DisplayName("질문별 기준값은 부를 때마다 읽는다 — 재기동 없이 바뀐 값이 보인다")
    void readsThresholdsPerRequest() {
      config();
      given(nicknameAiThresholds.snapshot()).willReturn(JUDGED_THRESHOLDS);

      MvcTestResult result = config();

      assertThat(result).bodyJson().extractingPath("$.ai.threshold").isEqualTo(0.7);
      assertThat(result).bodyJson().extractingPath("$.ai.thresholds.inappropriate").isEqualTo(0.65);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.ai.thresholdSources.political")
          .isEqualTo("last-known");
      then(nicknameAiThresholds).should(times(2)).snapshot();
    }

    @Test
    @DisplayName("판정기가 꺼져 있으면 active=false다")
    void reportsInactiveJudge() {
      given(nicknameAiJudge.active()).willReturn(false);

      assertThat(config()).bodyJson().extractingPath("$.ai.active").isEqualTo(false);
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"forbidden", "reserved", "allow"})
    @DisplayName("목록마다 리소스 경로·적재 항목 수·리소스 바이트의 SHA-256을 싣는다")
    void reportsWordLists(String name) throws IOException {
      String resource = LocalNicknameModerationController.LIST_RESOURCES.get(name);
      String sha;
      try (InputStream in = new ClassPathResource(resource).getInputStream()) {
        sha = LocalNicknameModerationController.sha256Hex(in.readAllBytes());
      }

      MvcTestResult result = config();

      assertThat(result)
          .bodyJson()
          .extractingPath("$.lists." + name + ".resource")
          .isEqualTo(resource);
      assertThat(result).bodyJson().extractingPath("$.lists." + name + ".sha256").isEqualTo(sha);
    }

    @Test
    @DisplayName("기동 때 읽은 판정기 소스의 SHA-256과 src/main 트리 지문을 싣는다")
    void reportsSourceSnapshot() throws IOException {
      // 테스트의 작업 디렉터리도 프로젝트 루트다(Gradle 기본) — 서버(bootTestRun)와 같은 자리에서 읽는다.
      String judgeSha =
          LocalNicknameModerationController.sha256Hex(
              Files.readAllBytes(Path.of(LocalNicknameModerationController.JUDGE_SOURCE)));

      MvcTestResult result = config();

      assertThat(result).bodyJson().extractingPath("$.sources.judgeSha256").isEqualTo(judgeSha);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.sources.mainTreeSha256")
          .asString()
          .matches("[0-9a-f]{64}");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.sources.mainTreeFiles")
          .asNumber()
          .satisfies(files -> assertThat(files.intValue()).isPositive());
    }

    @Test
    @DisplayName("소스가 없는 자리에서 뜨면 지문은 null이다 — 빈 값을 지어내지 않는다")
    void snapshotWithoutSources(@TempDir Path empty) {
      LocalNicknameModerationController.SourceSnapshot snapshot =
          LocalNicknameModerationController.SourceSnapshot.capture(empty);

      assertThat(snapshot.judgeSha256()).isNull();
      assertThat(snapshot.mainTreeSha256()).isNull();
      assertThat(snapshot.mainTreeFiles()).isNull();
    }

    @Test
    @DisplayName("트리 지문은 점으로 시작하는 파일을 빼고, 내용이 바뀌면 달라진다")
    void treeFingerprint(@TempDir Path root) throws IOException {
      Path main = Files.createDirectories(root.resolve("src/main/java"));
      Files.writeString(main.resolve("A.java"), "class A {}");
      String before =
          LocalNicknameModerationController.SourceSnapshot.capture(root).mainTreeSha256();

      Files.writeString(main.resolve(".DS_Store"), "noise");
      assertThat(LocalNicknameModerationController.SourceSnapshot.capture(root).mainTreeSha256())
          .isEqualTo(before);

      Files.writeString(main.resolve("A.java"), "class A { int x; }");
      assertThat(LocalNicknameModerationController.SourceSnapshot.capture(root).mainTreeSha256())
          .isNotEqualTo(before);
      // 산식 고정 — 평가 실행기(Python)가 같은 값을 뜬다: "java/A.java\t" + sha256(내용) + "\n"의 SHA-256.
      String line =
          "java/A.java\t"
              + LocalNicknameModerationController.sha256Hex(
                  "class A { int x; }".getBytes(StandardCharsets.UTF_8))
              + "\n";
      assertThat(LocalNicknameModerationController.SourceSnapshot.capture(root).mainTreeSha256())
          .isEqualTo(
              LocalNicknameModerationController.sha256Hex(line.getBytes(StandardCharsets.UTF_8)));
    }
  }

  @Nested
  @DisplayName("허용 문자 검사")
  class Format {

    @ParameterizedTest(name = "[{index}] \"{0}\"")
    @ValueSource(strings = {"ㅂㅏㅂㅗ", "12345", "바 보", "바보!", "", "abcdefghijklmnopqrstu"})
    @DisplayName("저장 요청에서 400인 닉네임은 400 invalid-request이고 뒤 판정을 부르지 않는다")
    void rejectsLikeSaveRequest(String nickname) {
      MvcTestResult result = check(nickname, false);

      assertThat(result).bodyJson().extractingPath("$.format.result").isEqualTo("rejected");
      assertThat(result).bodyJson().extractingPath("$.forbiddenWord.result").isEqualTo("skipped");
      assertThat(result).bodyJson().extractingPath("$.ai.result").isEqualTo("skipped");
      assertThat(result).bodyJson().extractingPath("$.ai.called").isEqualTo(false);
      assertThat(result).bodyJson().extractingPath("$.outcome.status").isEqualTo(400);
      assertThat(result).bodyJson().extractingPath("$.outcome.type").isEqualTo("invalid-request");
      assertThat(result).bodyJson().extractingPath("$.outcome.decidedBy").isEqualTo("format");
      then(nicknameModerator).shouldHaveNoInteractions();
      then(nicknameAiJudge).should(never()).assess(any(), any(), any(), any());
    }

    @Test
    @DisplayName("어긋난 제약의 이름을 싣는다")
    void namesViolatedConstraints() {
      assertThat(check("", false))
          .bodyJson()
          .extractingPath("$.format.violations")
          .asArray()
          .containsExactly("NotBlank", "Pattern");
      assertThat(check("12345", false))
          .bodyJson()
          .extractingPath("$.format.violations")
          .asArray()
          .containsExactly("Pattern");
    }

    @ParameterizedTest(name = "[{index}] \"{0}\"")
    @ValueSource(
        strings = {
          "아리스",
          "Aris2",
          "2026아리스",
          "가나다라마바사아자차카타파하가나다라마바",
          "ㅂㅏㅂㅗ",
          "12345",
          "바 보",
          "바보!",
          "ｂａｂｏ",
          "",
          "가나다라마바사아자차카타파하가나다라마바사"
        })
    @DisplayName("같은 닉네임을 저장 요청에 넣었을 때의 400 여부와 같다")
    void agreesWithSaveRequestValidation(String nickname) {
      given(userProfileService.replaceProfile(any()))
          .willReturn(
              new ProfileSaveResult(LocalDate.of(2001, 4, 16), nickname, 1L, Gender.MALE, "KR"));

      boolean saveRejected =
          saveProfile(nickname).getResponse().getStatus() == HttpStatus.BAD_REQUEST.value();

      assertThat(check(nickname, false))
          .bodyJson()
          .extractingPath("$.format.result")
          .isEqualTo(saveRejected ? "rejected" : "passed");
    }
  }

  @Nested
  @DisplayName("금칙어 차단")
  class ForbiddenWord {

    @BeforeEach
    void rejectByWord() {
      given(nicknameModerator.check(any())).willReturn(Verdict.rejected("바보", "바보"));
    }

    @Test
    @DisplayName("422 nickname-rejected이고 걸린 낱말·후보를 싣고 AI를 부르지 않는다")
    void rejectsWithoutAi() {
      MvcTestResult result = check("바보짱", false);

      assertThat(result).bodyJson().extractingPath("$.forbiddenWord.result").isEqualTo("rejected");
      assertThat(result).bodyJson().extractingPath("$.forbiddenWord.matchedWord").isEqualTo("바보");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.forbiddenWord.matchedList")
          .isEqualTo("forbidden");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.forbiddenWord.matchedCandidate")
          .isEqualTo("바보");
      assertThat(result).bodyJson().extractingPath("$.ai.result").isEqualTo("skipped");
      assertThat(result).bodyJson().extractingPath("$.outcome.status").isEqualTo(422);
      assertThat(result).bodyJson().extractingPath("$.outcome.type").isEqualTo("nickname-rejected");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.outcome.decidedBy")
          .isEqualTo("forbidden-word");
      then(nicknameAiJudge).should(never()).assess(any(), any(), any(), any());
    }

    @Test
    @DisplayName("AI까지 가지 않았으면 그 자리에서 읽은 질문별 기준값을 싣는다")
    void carriesFreshThresholdsWithoutAi() {
      MvcTestResult result = check("바보짱", false);

      assertThat(result).bodyJson().extractingPath("$.threshold").isEqualTo(0.7);
      assertThat(result).bodyJson().extractingPath("$.thresholds.political").isEqualTo(0.8);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.thresholdSources.political")
          .isEqualTo("redis");
    }

    @Test
    @DisplayName("aiAlways면 AI도 불러 비교하되, 실제로는 닿지 않는 단계로 표시하고 최종 판정은 금칙어다")
    void aiAlwaysComparesWithoutChangingOutcome() {
      given(nicknameAiJudge.assess(any(), any(), any(), any())).willReturn(rejectedBy(0.97, 0.01));

      MvcTestResult result = check("바보짱", true);

      assertThat(result).bodyJson().extractingPath("$.aiAlways").isEqualTo(true);
      assertThat(result).bodyJson().extractingPath("$.ai.result").isEqualTo("rejected");
      assertThat(result).bodyJson().extractingPath("$.ai.called").isEqualTo(true);
      assertThat(result).bodyJson().extractingPath("$.ai.reached").isEqualTo(false);
      assertThat(result).bodyJson().extractingPath("$.ai.answers[0].probability").isEqualTo(0.97);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.outcome.decidedBy")
          .isEqualTo("forbidden-word");
    }
  }

  @Test
  @DisplayName("예약어에 걸리면 같은 422이고 걸린 목록이 reserved다 — AI를 부르지 않는다")
  void reservedWordRejection() {
    given(nicknameModerator.check(any()))
        .willReturn(Verdict.rejected(Verdict.MatchedList.RESERVED, "운영자", "운영자", false));

    MvcTestResult result = check("운영자", false);

    assertThat(result).bodyJson().extractingPath("$.forbiddenWord.result").isEqualTo("rejected");
    assertThat(result)
        .bodyJson()
        .extractingPath("$.forbiddenWord.matchedList")
        .isEqualTo("reserved");
    assertThat(result).bodyJson().extractingPath("$.forbiddenWord.matchedWord").isEqualTo("운영자");
    assertThat(result).bodyJson().extractingPath("$.outcome.status").isEqualTo(422);
    assertThat(result).bodyJson().extractingPath("$.outcome.type").isEqualTo("nickname-rejected");
    assertThat(result).bodyJson().extractingPath("$.outcome.decidedBy").isEqualTo("forbidden-word");
    then(nicknameAiJudge).should(never()).assess(any(), any(), any(), any());
  }

  @Nested
  @DisplayName("자판 읽기")
  class KeyboardReading {

    @Test
    @DisplayName("금칙어 단계에 읽기와 읽기 후보를 싣는다 — 판정기와 같은 읽기 함수다")
    void reportsReadingAndCandidates() {
      MvcTestResult result = check("Tlqkfsus", false);

      assertThat(result)
          .bodyJson()
          .extractingPath("$.forbiddenWord.keyboardReading")
          .isEqualTo("씨발년");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.forbiddenWord.keyboardReadingCandidates")
          .asArray()
          .contains("씨발년");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.forbiddenWord.candidates")
          .asArray()
          .contains("tlqkfsus");
    }

    @Test
    @DisplayName("읽히는 영문 구간이 없으면 읽기는 null, 읽기 후보는 빈 목록이다")
    void noReading() {
      MvcTestResult result = check("아리스", false);

      assertThat(result).bodyJson().extractingPath("$.forbiddenWord.keyboardReading").isNull();
      assertThat(result)
          .bodyJson()
          .extractingPath("$.forbiddenWord.keyboardReadingCandidates")
          .asArray()
          .isEmpty();
    }

    @Test
    @DisplayName("읽기 후보에서 걸린 차단이면 그 표시를 싣는다")
    void marksRejectionViaReading() {
      given(nicknameModerator.check(any()))
          .willReturn(Verdict.rejectedByKeyboardReading("씨발", "씨발년"));

      MvcTestResult result = check("Tlqkfsus", false);

      assertThat(result).bodyJson().extractingPath("$.forbiddenWord.result").isEqualTo("rejected");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.forbiddenWord.matchedViaKeyboardReading")
          .isEqualTo(true);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.forbiddenWord.matchedCandidate")
          .isEqualTo("씨발년");
    }

    @Test
    @DisplayName("원문 후보에서 걸린 차단은 읽기 표시가 false다")
    void unmarkedRejectionAsTyped() {
      given(nicknameModerator.check(any())).willReturn(Verdict.rejected("바보", "바보"));

      assertThat(check("바보짱", false))
          .bodyJson()
          .extractingPath("$.forbiddenWord.matchedViaKeyboardReading")
          .isEqualTo(false);
    }
  }

  @Test
  @DisplayName("aiAlways면 허용 문자에서 걸려도 금칙어·AI 판정을 끝까지 돌리고, 최종 판정은 400 그대로다")
  void aiAlwaysRunsEveryStageAfterFormatFailure() {
    MvcTestResult result = check("ㅂㅏㅂㅗ", true);

    assertThat(result).bodyJson().extractingPath("$.forbiddenWord.result").isEqualTo("passed");
    assertThat(result).bodyJson().extractingPath("$.forbiddenWord.reached").isEqualTo(false);
    assertThat(result).bodyJson().extractingPath("$.ai.result").isEqualTo("passed");
    assertThat(result).bodyJson().extractingPath("$.ai.reached").isEqualTo(false);
    assertThat(result).bodyJson().extractingPath("$.outcome.status").isEqualTo(400);
    InOrder order = inOrder(nicknameModerator, nicknameAiJudge);
    order.verify(nicknameModerator).check("ㅂㅏㅂㅗ");
    order.verify(nicknameAiJudge).assess("ㅂㅏㅂㅗ", null, null, "local-cli");
  }

  @Nested
  @DisplayName("AI 판정")
  class Ai {

    @Test
    @DisplayName("차단이면 422 nickname-rejected이고 판정한 단계는 ai다")
    void rejection() {
      given(nicknameAiJudge.assess(any(), any(), any(), any())).willReturn(rejectedBy(0.93, 0.01));

      MvcTestResult result = check("아리스", false);

      assertThat(result).bodyJson().extractingPath("$.ai.result").isEqualTo("rejected");
      assertThat(result).bodyJson().extractingPath("$.ai.answers[0].probability").isEqualTo(0.93);
      assertThat(result).bodyJson().extractingPath("$.ai.answers[0].rejected").isEqualTo(true);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.ai.rejectedBy")
          .asArray()
          .containsExactly("inappropriate_nickname");
      assertThat(result).bodyJson().extractingPath("$.outcome.status").isEqualTo(422);
      assertThat(result).bodyJson().extractingPath("$.outcome.type").isEqualTo("nickname-rejected");
      assertThat(result).bodyJson().extractingPath("$.outcome.decidedBy").isEqualTo("ai");
    }

    @Test
    @DisplayName("거부도 422이고 확률 없이 거부로 표시한다")
    void refusal() {
      given(nicknameAiJudge.assess(any(), any(), any(), any()))
          .willReturn(
              new Assessment(
                  Outcome.REJECTED,
                  null,
                  List.of(
                      new QuestionVerdict(INAPPROPRIATE, 0.1, false, false),
                      new QuestionVerdict(POLITICAL, null, true, true),
                      new QuestionVerdict(IMPERSONATION, 0.01, false, false)),
                  null,
                  Duration.ofMillis(5),
                  9L,
                  JUDGED_THRESHOLDS));

      MvcTestResult result = check("아리스", false);

      assertThat(result).bodyJson().extractingPath("$.ai.refused").isEqualTo(true);
      assertThat(result).bodyJson().extractingPath("$.ai.answers[1].refused").isEqualTo(true);
      assertThat(result).bodyJson().extractingPath("$.ai.answers[1].probability").isNull();
      assertThat(result)
          .bodyJson()
          .extractingPath("$.ai.rejectedBy")
          .asArray()
          .containsExactly("political_nickname");
      assertThat(result).bodyJson().extractingPath("$.outcome.status").isEqualTo(422);
    }

    @Test
    @DisplayName("정치 질문만 막아도 422이고 막은 질문이 정치다")
    void politicalRejection() {
      given(nicknameAiJudge.assess(any(), any(), any(), any())).willReturn(rejectedBy(0.02, 0.96));

      MvcTestResult result = check("아리스", false);

      assertThat(result).bodyJson().extractingPath("$.ai.answers[1].probability").isEqualTo(0.96);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.ai.rejectedBy")
          .asArray()
          .containsExactly("political_nickname");
      assertThat(result).bodyJson().extractingPath("$.outcome.status").isEqualTo(422);
      assertThat(result).bodyJson().extractingPath("$.outcome.decidedBy").isEqualTo("ai");
    }

    @Test
    @DisplayName("사칭 질문만 막아도 422이고 막은 질문이 사칭이다")
    void impersonationRejection() {
      given(nicknameAiJudge.assess(any(), any(), any(), any()))
          .willReturn(rejectedBy(0.01, 0.0, 0.97));

      MvcTestResult result = check("아리스", false);

      assertThat(result).bodyJson().extractingPath("$.ai.answers[2].probability").isEqualTo(0.97);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.ai.rejectedBy")
          .asArray()
          .containsExactly("impersonation_nickname");
      assertThat(result).bodyJson().extractingPath("$.outcome.status").isEqualTo(422);
    }

    @Test
    @DisplayName("판정기가 입력에 실어 보낸 자판 읽기를 그대로 싣는다")
    void carriesKeyboardReadingSent() {
      given(nicknameAiJudge.assess(any(), any(), any(), any()))
          .willReturn(
              new Assessment(
                  Outcome.PASSED,
                  "병신",
                  AI_PASSED.questions(),
                  null,
                  Duration.ofMillis(5),
                  9L,
                  JUDGED_THRESHOLDS));

      MvcTestResult result = check("qudtls", false);

      assertThat(result).bodyJson().extractingPath("$.ai.keyboardReading").isEqualTo("병신");
    }

    @Test
    @DisplayName("판정 불가면 503 nickname-check-unavailable이고 원인 종류를 싣는다")
    void unavailable() {
      given(nicknameAiJudge.assess(any(), any(), any(), any()))
          .willReturn(
              new Assessment(
                  Outcome.UNAVAILABLE,
                  null,
                  List.of(),
                  "timeout",
                  Duration.ofMillis(3001),
                  null,
                  JUDGED_THRESHOLDS));

      MvcTestResult result = check("아리스", false);

      assertThat(result).bodyJson().extractingPath("$.ai.result").isEqualTo("unavailable");
      assertThat(result).bodyJson().extractingPath("$.ai.cause").isEqualTo("timeout");
      assertThat(result).bodyJson().extractingPath("$.ai.latencyMs").isEqualTo(3001.0);
      assertThat(result).bodyJson().extractingPath("$.outcome.status").isEqualTo(503);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.outcome.type")
          .isEqualTo("nickname-check-unavailable");
    }

    @Test
    @DisplayName("꺼져 있으면 부르지 않은 것으로 표시하고 200이다 — 저장 경로도 통과로 다룬다")
    void disabled() {
      given(nicknameAiJudge.active()).willReturn(false);
      given(nicknameAiJudge.assess(any(), any(), any(), any()))
          .willReturn(new Assessment(Outcome.DISABLED, null, List.of(), null, null, null, null));

      MvcTestResult result = check("아리스", false);

      assertThat(result).bodyJson().extractingPath("$.ai.result").isEqualTo("disabled");
      assertThat(result).bodyJson().extractingPath("$.ai.called").isEqualTo(false);
      assertThat(result).bodyJson().extractingPath("$.ai.active").isEqualTo(false);
      assertThat(result).bodyJson().extractingPath("$.ai.latencyMs").isNull();
      assertThat(result).bodyJson().extractingPath("$.outcome.status").isEqualTo(200);
      assertThat(result).bodyJson().extractingPath("$.thresholds.inappropriate").isEqualTo(0.8);
    }
  }

  @Test
  @DisplayName("nickname이 없으면 시험할 것이 없어 400 invalid-request다")
  void rejectsMissingNickname() {
    MvcTestResult result =
        mvc.post()
            .uri(LocalNicknameModerationController.PATH)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"aiAlways\":true}")
            .exchange();

    assertThat(result)
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
    then(nicknameModerator).shouldHaveNoInteractions();
  }

  /** 부적절·정치 확률로 판정한 차단 상세 — 기준값 0.7, 사칭은 낮다. */
  private static Assessment rejectedBy(double inappropriate, double political) {
    return rejectedBy(inappropriate, political, 0.01);
  }

  /** 세 질문의 확률로 판정한 차단 상세 — 기준값 0.7. */
  private static Assessment rejectedBy(
      double inappropriate, double political, double impersonation) {
    return new Assessment(
        Outcome.REJECTED,
        null,
        List.of(
            new QuestionVerdict(INAPPROPRIATE, inappropriate, false, inappropriate >= 0.7),
            new QuestionVerdict(POLITICAL, political, false, political >= 0.7),
            new QuestionVerdict(IMPERSONATION, impersonation, false, impersonation >= 0.7)),
        null,
        Duration.ofMillis(5),
        9L,
        JUDGED_THRESHOLDS);
  }

  private MvcTestResult check(String nickname, boolean aiAlways) {
    return mvc.post()
        .uri(LocalNicknameModerationController.PATH)
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"nickname\":\"%s\",\"aiAlways\":%s}".formatted(nickname, aiAlways))
        .exchange();
  }

  /** 출처를 JSON 값 그대로({@code "\"local-eval\""}·{@code "null"}) 실어 부른다. */
  private MvcTestResult checkWithOrigin(String nickname, String originJson) {
    return mvc.post()
        .uri(LocalNicknameModerationController.PATH)
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"nickname\":\"%s\",\"origin\":%s}".formatted(nickname, originJson))
        .exchange();
  }

  private MvcTestResult config() {
    return mvc.get()
        .uri(LocalNicknameModerationController.PATH + LocalNicknameModerationController.CONFIG_PATH)
        .exchange();
  }

  private MvcTestResult saveProfile(String nickname) {
    return mvc.put()
        .uri("/v1/users/me/profile")
        .header(HEADER, String.valueOf(USER_ID))
        .contentType(MediaType.APPLICATION_JSON)
        .content(
            "{\"nickname\":\"%s\",\"gender\":\"MALE\",\"countryCode\":\"KR\"}".formatted(nickname))
        .exchange();
  }
}
