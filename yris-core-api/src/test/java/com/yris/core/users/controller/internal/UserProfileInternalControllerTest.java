package com.yris.core.users.controller.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import com.yris.core.testsupport.CapturedLogs;
import com.yris.core.users.dto.interdomain.query.DisplayNamesQuery;
import com.yris.core.users.dto.interdomain.result.DisplayNameResult;
import com.yris.core.users.service.UserProfileService;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * 서비스 간 표시 이름 조회의 웹 경계 — {@code ids} 파싱·검증, 결과를 응답 모양으로 옮기는 조립, 요약 로그.
 *
 * <p>조회 규칙(활성 사용자만·쿼리 한 번)은 저장소 몫이라 여기서는 서비스를 목으로 둔다. 요청은 내부 포트로 들어온 것으로 맞춘다 — 내부 포트 가드가 이 슬라이스에 뜨든
 * 안 뜨든 결과가 같게 하려는 것이다.
 */
@WebMvcTest(UserProfileInternalController.class)
class UserProfileInternalControllerTest {

  private static final String PATH = "/v1/internal/users/profiles";

  /** 내부 포트 기본값 — 가드가 뜨면 이 포트로 온 요청만 내부 컨트롤러에 닿는다. */
  private static final int INTERNAL_PORT = 8081;

  private static final UUID ALICE = UUID.fromString("0198f1c2-7a3b-7c4d-8e5f-60718293a4b5");
  private static final UUID BOB = UUID.fromString("0198f1c2-7a3b-7c4d-8e5f-60718293a4b6");
  private static final UUID MISSING = UUID.fromString("0198f1c2-7a3b-7c4d-8e5f-60718293a4b7");

  @Autowired private MockMvcTester mvc;

  @MockitoBean private UserProfileService userProfileService;

  @Nested
  @DisplayName("조회 성공")
  class Found {

    @Test
    @DisplayName("활성 사용자마다 userId·nickname·nicknameCode 세 필드만 싣고 캐시 헤더를 두지 않는다")
    void returnsThreeFieldsPerUser() {
      givenFound(
          new DisplayNameResult(ALICE, "민우", 184233L), new DisplayNameResult(BOB, "의현", 1233L));

      MvcTestResult result = get(ALICE + "," + BOB);

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$").asMap().containsOnlyKeys("items");
      assertThat(result).bodyJson().extractingPath("$.items").asArray().hasSize(2);
      for (int i = 0; i < 2; i++) {
        assertThat(result)
            .bodyJson()
            .extractingPath("$.items[" + i + "]")
            .asMap()
            .containsOnlyKeys("userId", "nickname", "nicknameCode");
        assertThat(result)
            .bodyJson()
            .extractingPath("$.items[" + i + "].nicknameCode")
            .asString()
            .matches("^\\d{6}$");
      }
      assertThat(result).doesNotContainHeader(HttpHeaders.CACHE_CONTROL);
    }

    @Test
    @DisplayName("코드는 저장된 숫자를 6자리로 0 채운 문자열이다")
    void padsCodeToSixDigits() {
      givenFound(new DisplayNameResult(ALICE, "민우", 123L));

      assertThat(get(ALICE.toString()))
          .bodyJson()
          .extractingPath("$.items[0].nicknameCode")
          .isEqualTo("000123");
    }

    @Test
    @DisplayName("없는 사용자는 빠지고 찾은 사용자만 싣는다")
    void omitsMissingUsers() {
      givenFound(new DisplayNameResult(ALICE, "민우", 184233L));

      MvcTestResult result = get(MISSING + "," + ALICE);

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.items").asArray().hasSize(1);
      assertThat(result).bodyJson().extractingPath("$.items[0].userId").isEqualTo(ALICE.toString());
    }

    @Test
    @DisplayName("모두 없으면 빈 배열로 200이다")
    void returnsEmptyItemsWhenNoneFound() {
      givenFound();

      MvcTestResult result = get(MISSING.toString());

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.items").asArray().isEmpty();
    }

    @Test
    @DisplayName("인증 헤더 없이도 200이다")
    void needsNoAuthorization() {
      givenFound(new DisplayNameResult(ALICE, "민우", 184233L));

      assertThat(get(ALICE.toString())).hasStatusOk();
    }
  }

  @Nested
  @DisplayName("ids 해석")
  class Parsing {

    @Test
    @DisplayName("대문자 표기와 앞뒤 공백이 낀 토큰도 같은 사용자로 해석한다")
    void normalizesCaseAndSurroundingSpaces() {
      givenFound();

      get(ALICE.toString().toUpperCase(Locale.ROOT) + ", " + BOB + " ");

      assertThat(capturedQuery().uids()).containsExactly(ALICE, BOB);
    }

    @Test
    @DisplayName("같은 식별자를 두 번 보내면 하나로 합쳐 서비스에 넘긴다")
    void mergesDuplicates() {
      givenFound();

      get(ALICE + "," + ALICE);

      assertThat(capturedQuery().uids()).hasSize(1).containsExactly(ALICE);
    }

    @Test
    @DisplayName("서로 다른 100개는 받는다")
    void acceptsOneHundredDistinct() {
      givenFound();

      assertThat(get(joined(distinctIds(100)))).hasStatusOk();
      assertThat(capturedQuery().uids()).hasSize(100);
    }

    @Test
    @DisplayName("서로 다른 101개는 400이다")
    void rejectsOneHundredOneDistinct() {
      assertInvalid(get(joined(distinctIds(101))));
    }

    @Test
    @DisplayName("101토큰이어도 중복을 합쳐 100개면 받는다")
    void countsAfterMergingDuplicates() {
      givenFound();
      List<UUID> ids = new ArrayList<>(distinctIds(100));
      ids.add(ids.getFirst());

      assertThat(get(joined(ids))).hasStatusOk();
      assertThat(capturedQuery().uids()).hasSize(100);
    }
  }

  @Nested
  @DisplayName("형식 위반")
  class Invalid {

    @Test
    @DisplayName("ids가 없으면 400이다")
    void rejectsMissingIds() {
      assertInvalid(mvc.get().uri(PATH).with(onInternalPort()).exchange());
    }

    @ParameterizedTest(name = "[{index}] ids={0}")
    @MethodSource(
        "com.yris.core.users.controller.internal.UserProfileInternalControllerTest#malformedIds")
    @DisplayName("빈 값·빈 토큰·UUID 아닌 값·비정규 표기는 요청 전체를 400으로 거절하고 거부 값을 싣지 않는다")
    void rejectsMalformedIds(String ids, String rejectedToken) {
      MvcTestResult result = get(ids);

      assertInvalid(result);
      if (!rejectedToken.isEmpty()) {
        assertThat(result)
            .bodyJson()
            .extractingPath("$.detail")
            .asString()
            .doesNotContain(rejectedToken);
      }
    }
  }

  @Nested
  @DisplayName("요약 로그")
  class SummaryLog {

    @Test
    @DisplayName("200이면 요청 개수와 찾은 개수만 한 줄 남기고 식별자·닉네임은 싣지 않는다")
    void logsCountsOnly() {
      givenFound(new DisplayNameResult(ALICE, "민우", 184233L));

      try (CapturedLogs logs = CapturedLogs.of(UserProfileInternalController.class)) {
        assertThat(get(ALICE + "," + MISSING)).hasStatusOk();

        assertThat(logs.infos()).containsExactly("users.profiles.internal requested=2 found=1");
        assertThat(allOf(logs))
            .noneMatch(line -> line.contains(ALICE.toString()))
            .noneMatch(line -> line.contains(MISSING.toString()))
            .noneMatch(line -> line.contains("민우"));
      }
    }

    @ParameterizedTest(name = "[{index}] ids={0}")
    @MethodSource(
        "com.yris.core.users.controller.internal.UserProfileInternalControllerTest#rejectedIds")
    @DisplayName("400이면 요약 줄을 남기지 않고 요청 식별자·거부 토큰도 싣지 않는다")
    void logsNothingOnRejection(String ids, String rejectedToken) {
      try (CapturedLogs logs = CapturedLogs.of(UserProfileInternalController.class)) {
        assertInvalid(
            ids == null ? mvc.get().uri(PATH).with(onInternalPort()).exchange() : get(ids));

        assertThat(allOf(logs))
            .noneMatch(line -> line.contains("users.profiles.internal"))
            .noneMatch(line -> !rejectedToken.isEmpty() && line.contains(rejectedToken))
            .noneMatch(line -> line.contains(ALICE.toString()) || line.contains(BOB.toString()));
      }
    }
  }

  /** 행 인자: 보낼 {@code ids} 원문, 응답 {@code detail}에 없어야 할 거부 토큰(없으면 빈 문자열). */
  static Stream<Arguments> malformedIds() {
    return Stream.of(
        Arguments.of("", ""),
        Arguments.of(ALICE + "," + BOB + ",", ""),
        Arguments.of(ALICE + ",," + BOB, ""),
        Arguments.of(ALICE + ",not-a-uuid", "not-a-uuid"),
        Arguments.of("1-1-1-1-1", "1-1-1-1-1"));
  }

  /** 형식 위반 입력 전부 — 누락(null)과 {@link #malformedIds()}. */
  static Stream<Arguments> rejectedIds() {
    return Stream.concat(Stream.of(Arguments.of(null, "")), malformedIds());
  }

  private MvcTestResult get(String ids) {
    // 쿼리 원문을 URI 템플릿에 넣으면 인코딩이 한 번 더 걸려 공백·쉼표가 바뀐다 — 파라미터 값으로 넣는다.
    return mvc.get().uri(PATH).param("ids", ids).with(onInternalPort()).exchange();
  }

  private static RequestPostProcessor onInternalPort() {
    return request -> {
      request.setLocalPort(INTERNAL_PORT);
      return request;
    };
  }

  private void givenFound(DisplayNameResult... results) {
    given(userProfileService.findDisplayNames(any())).willReturn(List.of(results));
  }

  private DisplayNamesQuery capturedQuery() {
    ArgumentCaptor<DisplayNamesQuery> query = ArgumentCaptor.forClass(DisplayNamesQuery.class);
    then(userProfileService).should().findDisplayNames(query.capture());
    return query.getValue();
  }

  /** 형식 위반은 400 {@code invalid-request}이고 서비스까지 가지 않는다. */
  private void assertInvalid(MvcTestResult result) {
    assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("invalid-request");
    then(userProfileService).should(never()).findDisplayNames(any());
  }

  private static List<UUID> distinctIds(int count) {
    return IntStream.range(0, count).mapToObj(i -> UUID.randomUUID()).toList();
  }

  private static String joined(List<UUID> ids) {
    return String.join(",", ids.stream().map(UUID::toString).toList());
  }

  private static List<String> allOf(CapturedLogs logs) {
    return Stream.of(logs.infos(), logs.warnings(), logs.errors()).flatMap(List::stream).toList();
  }
}
