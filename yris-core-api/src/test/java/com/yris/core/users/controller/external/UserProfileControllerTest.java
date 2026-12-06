package com.yris.core.users.controller.external;

import static com.yris.core.progress.AuthenticatedRequestConfig.HEADER;
import static com.yris.core.progress.AuthenticatedRequestConfig.USER_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import com.yris.core.common.AuthProvider;
import com.yris.core.common.Gender;
import com.yris.core.progress.AuthenticatedRequestConfig;
import com.yris.core.users.dto.interdomain.command.UpdateProfileCommand;
import com.yris.core.users.dto.interdomain.query.ProfileDetailQuery;
import com.yris.core.users.dto.interdomain.result.ProfileDetailResult;
import com.yris.core.users.dto.interdomain.result.ProfileSaveResult;
import com.yris.core.users.exception.NicknameChangeCooldownException;
import com.yris.core.users.exception.NicknameCheckUnavailableException;
import com.yris.core.users.exception.NicknameRejectedException;
import com.yris.core.users.service.NicknameAttemptLimit;
import com.yris.core.users.service.UserProfileService;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 프로필 일괄 조회·수정의 웹 경계 — 이 계층이 소유한 판정 셋을 본다.
 *
 * <p>① 계약에 없는 필드({@code birthDate}·{@code language}·{@code nicknameCode})가 커맨드에 실리지 않는지 ② 세 항목의 필수와
 * 닉네임의 길이·허용 문자, 와이어 문자열↔enum 해석, 그 실패의 400 ③ 결과를 응답 모양으로 옮기는 조립(0 채움·대문자 provider). 저장·재발급·판정 규칙은
 * 서비스 몫이라 여기서 보지 않는다.
 */
@WebMvcTest(UserProfileController.class)
@Import(AuthenticatedRequestConfig.class)
class UserProfileControllerTest {

  private static final LocalDate BIRTH_DATE = LocalDate.of(2001, 4, 16);

  /** 세 항목이 전부 채워진 본문 — 저장 계약의 최소 본문이다(LD-7). */
  private static final String FULL_BODY =
      "{\"nickname\":\"meowing\",\"gender\":\"MALE\",\"countryCode\":\"KR\"}";

  @Autowired private MockMvcTester mvc;

  @MockitoBean private UserProfileService userProfileService;

  /** 닉네임 칸 400을 세는 부품 — 웹 경계의 어드바이스({@code NicknameValidationRejectionAdvice})가 부른다. */
  @MockitoBean private NicknameAttemptLimit nicknameAttemptLimit;

  @Nested
  @DisplayName("프로필 조회")
  class Query {

    @Test
    @DisplayName("계정 정보 3종과 프로필 5종을 정확히 그 키로 싣는다")
    void returnsAccountAndProfile() {
      given(userProfileService.getProfile(any())).willReturn(savedProfile());

      MvcTestResult result = getProfile();

      assertThat(result).hasStatusOk();
      assertThat(result)
          .bodyJson()
          .extractingPath("$")
          .asMap()
          .containsOnlyKeys(
              "account", "birthDate", "nickname", "nicknameCode", "gender", "countryCode");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.account")
          .asMap()
          .containsOnlyKeys("name", "email", "provider");
      assertThat(result).bodyJson().extractingPath("$.account.name").isEqualTo("의현");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.account.email")
          .isEqualTo("yris.user@example.com");
      // 로그인 수단은 저장 값 그대로 대문자다 — 화면이 이 값으로 표시 문구를 찾는다.
      assertThat(result).bodyJson().extractingPath("$.account.provider").isEqualTo("GOOGLE");
      assertThat(result).bodyJson().extractingPath("$.birthDate").isEqualTo("2001-04-16");
      assertThat(result).bodyJson().extractingPath("$.nickname").isEqualTo("meowing");
      // 표시용 # 접두는 FE가 붙인다 — 저장된 숫자를 6자리로 채운 문자열까지가 서버 몫이다.
      assertThat(result).bodyJson().extractingPath("$.nicknameCode").isEqualTo("000123");
      assertThat(result).bodyJson().extractingPath("$.gender").isEqualTo("MALE");
      assertThat(result).bodyJson().extractingPath("$.countryCode").isEqualTo("KR");
    }

    @Test
    @DisplayName("서비스에는 인증된 사용자 id만 넘긴다")
    void passesOnlyUserId() {
      given(userProfileService.getProfile(any())).willReturn(savedProfile());

      getProfile();

      then(userProfileService).should().getProfile(new ProfileDetailQuery(USER_ID));
    }
  }

  @Nested
  @DisplayName("프로필 수정")
  class Update {

    @Test
    @DisplayName("계약에 없는 필드를 본문에 실어도 커맨드에 실리지 않는다")
    void ignoresFieldsOutsideTheContract() {
      // 필드를 두고 무시하는 것이 아니라 요청 DTO에 자리가 없다.
      String body =
          """
          {
            "birthDate": "1999-12-31",
            "nickname": "meowing",
            "nicknameCode": "999999",
            "gender": "MALE",
            "countryCode": "KR",
            "language": "ko"
          }
          """;
      givenSaved();

      assertThat(updateProfile(body)).hasStatusOk();

      then(userProfileService)
          .should()
          .replaceProfile(new UpdateProfileCommand(USER_ID, "meowing", Gender.MALE, "KR"));
    }

    @Test
    @DisplayName("저장 성공은 200과 저장된 프로필 5종이고 계정 정보는 싣지 않는다")
    void returnsSavedProfile() {
      given(userProfileService.replaceProfile(any()))
          .willReturn(new ProfileSaveResult(BIRTH_DATE, "meowing", 123L, Gender.FEMALE, "ZZ"));

      MvcTestResult result =
          updateProfile("{\"nickname\":\"meowing\",\"gender\":\"FEMALE\",\"countryCode\":\"ZZ\"}");

      assertThat(result).hasStatusOk();
      assertThat(result)
          .bodyJson()
          .extractingPath("$")
          .asMap()
          .containsOnlyKeys("birthDate", "nickname", "nicknameCode", "gender", "countryCode");
      assertThat(result).bodyJson().extractingPath("$.birthDate").isEqualTo("2001-04-16");
      assertThat(result).bodyJson().extractingPath("$.nickname").isEqualTo("meowing");
      // 조회와 같은 0 채움이다 — 빠지면 저장 직후 화면만 #123이 된다.
      assertThat(result).bodyJson().extractingPath("$.nicknameCode").isEqualTo("000123");
      assertThat(result).bodyJson().extractingPath("$.gender").isEqualTo("FEMALE");
      assertThat(result).bodyJson().extractingPath("$.countryCode").isEqualTo("ZZ");
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(
        strings = {
          "{\"nickname\":\"meowing\",\"countryCode\":\"KR\"}",
          "{\"nickname\":\"meowing\",\"gender\":\"MALE\"}",
          "{\"nickname\":\"meowing\"}",
          "{\"nickname\":\"meowing\",\"gender\":null,\"countryCode\":null}",
          "{\"nickname\":\"meowing\",\"gender\":\"\",\"countryCode\":\"\"}"
        })
    @DisplayName("성별·국가가 없거나 null·빈 문자열이면 400 invalid-request이고 서비스를 부르지 않는다")
    void rejectsMissingGenderOrCountry(String body) {
      // 비우는 대신 거부한다 — 성별·국가가 빈 계정이 없다는 것을 서버가 지킨다(LD-7).
      assertBadRequest(updateProfile(body));

      then(userProfileService).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("국가 코드는 대문자로 굳혀 넘긴다")
    void normalizesCountryCode() {
      givenSaved();

      assertThat(
              updateProfile(
                  "{\"nickname\":\"meowing\",\"gender\":\"MALE\",\"countryCode\":\"kr\"}"))
          .hasStatusOk();

      then(userProfileService)
          .should()
          .replaceProfile(new UpdateProfileCommand(USER_ID, "meowing", Gender.MALE, "KR"));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"아리스Aris", "son1108", "아리스2", "2026아리스"})
    @DisplayName("한글·영문·숫자를 섞은 닉네임은 그대로 통과한다")
    void acceptsMixedScriptNickname(String nickname) {
      givenSaved();

      assertThat(updateProfile(bodyWithNickname(nickname))).hasStatusOk();
    }

    @Test
    @DisplayName("한글 20자 닉네임은 통과한다")
    void acceptsTwentyCharacterNickname() {
      givenSaved();

      assertThat(updateProfile(bodyWithNickname("가나다라마바사아자차카타파하가나다라마바"))).hasStatusOk();
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"아리스 왕자", "아리스☆", "ㅂㅏ보", "ㅋㅋ", "Ａris", "아리스２", "1108"})
    @DisplayName("완성형 음절·영문·숫자 밖 문자가 있거나 숫자만이면 400 invalid-request로 거부한다")
    void rejectsDisallowedCharacters(String nickname) {
      assertBadRequest(updateProfile(bodyWithNickname(nickname)));

      // 판정은 서비스 몫인데 요청 검증이 앞서므로 아예 호출되지 않는다.
      then(userProfileService).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("문자 위반과 금칙어가 함께 걸리면 400이 먼저다")
    void prefersBadRequestOverModeration() {
      // 바.보는 판정이 차단할 표기지만 구두점 때문에 요청 검증에서 먼저 끊긴다.
      assertBadRequest(updateProfile(bodyWithNickname("바.보")));

      then(userProfileService).shouldHaveNoInteractions();
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"", "가나다라마바사아자차카타파하가나다라마바사"})
    @DisplayName("길이가 1~20자 밖이면 400 invalid-request로 거부한다")
    void rejectsNicknameOutsideLengthRange(String nickname) {
      assertBadRequest(updateProfile(bodyWithNickname(nickname)));
    }

    @Test
    @DisplayName("닉네임이 없으면 400 invalid-request로 거부한다")
    void rejectsMissingNickname() {
      // 표시 이름에 폴백이 없어 비우는 것을 허용할 수 없다.
      assertBadRequest(updateProfile("{\"gender\":\"MALE\",\"countryCode\":\"KR\"}"));

      then(userProfileService).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("지원하지 않는 성별이면 400 invalid-request로 거부한다")
    void rejectsUnsupportedGender() {
      assertBadRequest(
          updateProfile("{\"nickname\":\"meowing\",\"gender\":\"X\",\"countryCode\":\"KR\"}"));
    }

    @Test
    @DisplayName("국가 코드가 2자가 아니면 400 invalid-request로 거부한다")
    void rejectsMalformedCountryCode() {
      assertBadRequest(
          updateProfile("{\"nickname\":\"meowing\",\"gender\":\"MALE\",\"countryCode\":\"KOR\"}"));
    }

    @Test
    @DisplayName("닉네임 판정이 차단하면 422 nickname-rejected로 나가고 걸린 낱말은 싣지 않는다")
    void mapsNicknameRejectionTo422() {
      // 어떤 낱말에 걸렸는지 알려 주면 그것이 곧 우회 표기를 찾는 탐침이 된다 — 본문은 고정 문구뿐이다.
      willThrow(new NicknameRejectedException()).given(userProfileService).replaceProfile(any());

      MvcTestResult result = updateProfile(bodyWithNickname("바보짱"));

      assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
      assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("nickname-rejected");
      assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("다른 이름을 골라 주세요.");
      assertThat(result).bodyText().doesNotContain("바보");
    }

    @Test
    @DisplayName("12시간 제한에 걸리면 429 nickname-change-cooldown이고 nextChangeAt을 ISO-8601 UTC 문자열로 싣는다")
    void mapsCooldownTo429WithNextChangeAt() {
      // 이름·형식은 화면과 맞춘 계약이다 — 숫자 타임스탬프나 다른 키로 나가면 화면이 시각을 못 그린다.
      willThrow(new NicknameChangeCooldownException(Instant.parse("2026-10-18T03:00:00Z")))
          .given(userProfileService)
          .replaceProfile(any());

      MvcTestResult result = updateProfile(bodyWithNickname("nyang"));

      assertThat(result).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
      assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("nickname-change-cooldown");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.nextChangeAt")
          .isEqualTo("2026-10-18T03:00:00Z");
    }

    @Test
    @DisplayName("AI 판정을 받지 못하면 503 nickname-check-unavailable이고 원인은 싣지 않는다")
    void mapsUnavailableTo503() {
      willThrow(new NicknameCheckUnavailableException())
          .given(userProfileService)
          .replaceProfile(any());

      MvcTestResult result = updateProfile(bodyWithNickname("nyang"));

      assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("nickname-check-unavailable");
      assertThat(result)
          .bodyJson()
          .extractingPath("$")
          .asMap()
          .containsOnlyKeys("type", "title", "status", "detail", "instance");
    }
  }

  @Nested
  @DisplayName("닉네임 칸 400의 거절 시도 셈")
  class NicknameRejectionCount {

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(
        strings = {
          "{\"gender\":\"MALE\",\"countryCode\":\"KR\"}",
          "{\"nickname\":null,\"gender\":\"MALE\",\"countryCode\":\"KR\"}",
          "{\"nickname\":\"\",\"gender\":\"MALE\",\"countryCode\":\"KR\"}",
          "{\"nickname\":\"아리스 왕자\",\"gender\":\"MALE\",\"countryCode\":\"KR\"}",
          "{\"nickname\":\"가나다라마바사아자차카타파하가나다라마바사\",\"gender\":\"MALE\",\"countryCode\":\"KR\"}"
        })
    @DisplayName("닉네임 칸 위반(없음·null·빈 값·허용 문자·21자)은 400이고 회원의 거절 횟수를 한 번 올린다")
    void countsNicknameViolations(String body) {
      given(nicknameAttemptLimit.enabled()).willReturn(true);

      assertBadRequest(updateProfile(body));

      then(nicknameAttemptLimit).should(times(1)).countRejection(USER_ID);
      then(userProfileService).shouldHaveNoInteractions();
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(
        strings = {
          "{\"nickname\":\"meowing\",\"gender\":\"\",\"countryCode\":\"KR\"}",
          "{\"nickname\":\"meowing\",\"gender\":\"MALE\",\"countryCode\":\"KOR\"}",
          "{\"nickname\":\"meowing\",\"gender\":\"ALIEN\",\"countryCode\":\"KR\"}",
          "{\"nickname\":"
        })
    @DisplayName("성별·국가만 틀린 400, 컨트롤러의 성별 값 400, 깨진 JSON은 세지 않는다")
    void doesNotCountOtherBadRequests(String body) {
      given(nicknameAttemptLimit.enabled()).willReturn(true);

      assertBadRequest(updateProfile(body));

      then(nicknameAttemptLimit).should(never()).countRejection(anyLong());
    }

    @Test
    @DisplayName("닉네임 판정 스위치가 꺼져 있으면 닉네임 칸 400도 세지 않는다")
    void switchOffDoesNotCount() {
      given(nicknameAttemptLimit.enabled()).willReturn(false);

      assertBadRequest(updateProfile(bodyWithNickname("아리스 왕자")));

      then(nicknameAttemptLimit).should(never()).countRejection(anyLong());
    }

    @Test
    @DisplayName("세는 400도 본문은 전역 처리기의 400 그대로다 — 키 다섯과 type·detail")
    void keepsGlobalBadRequestBody() {
      given(nicknameAttemptLimit.enabled()).willReturn(true);

      MvcTestResult counted = updateProfile(bodyWithNickname("아리스 왕자"));
      MvcTestResult notCounted =
          updateProfile("{\"nickname\":\"meowing\",\"gender\":\"\",\"countryCode\":\"KR\"}");

      assertThat(counted)
          .bodyJson()
          .extractingPath("$")
          .asMap()
          .containsOnlyKeys("type", "title", "status", "detail", "instance");
      assertThat(counted).bodyJson().extractingPath("$.type").isEqualTo("invalid-request");
      assertThat(counted).bodyJson().extractingPath("$.title").isEqualTo("Bad Request");
      assertThat(counted).bodyJson().extractingPath("$.instance").isEqualTo("/v1/users/me/profile");
      assertThat(bodyOf(counted)).isEqualTo(bodyOf(notCounted));
    }
  }

  @Nested
  @DisplayName("미인증")
  class Unauthenticated {

    @Test
    @DisplayName("조회는 인증 없이 오면 401 unauthenticated로 끝난다")
    void rejectsQueryWithoutAuthentication() {
      assertUnauthenticated(mvc.get().uri("/v1/users/me/profile").exchange());
    }

    @Test
    @DisplayName("수정은 인증 없이 오면 401 unauthenticated로 끝난다")
    void rejectsUpdateWithoutAuthentication() {
      assertUnauthenticated(
          mvc.put()
              .uri("/v1/users/me/profile")
              .contentType(MediaType.APPLICATION_JSON)
              .content(FULL_BODY)
              .exchange());
    }
  }

  private static ProfileDetailResult savedProfile() {
    return new ProfileDetailResult(
        new ProfileDetailResult.Account("의현", "yris.user@example.com", AuthProvider.GOOGLE),
        BIRTH_DATE,
        "meowing",
        123L,
        Gender.MALE,
        "KR");
  }

  /** 저장 결과 스텁 — 없으면 응답 조립이 {@code null}을 읽는다. 값 자체는 응답 조립 케이스가 따로 본다. */
  private void givenSaved() {
    given(userProfileService.replaceProfile(any()))
        .willReturn(new ProfileSaveResult(BIRTH_DATE, "meowing", 123L, Gender.MALE, "KR"));
  }

  /** 닉네임만 흔들고 성별·국가는 채운 본문 — 닉네임 검증을 보는 케이스가 필수 누락 400에 섞이지 않게 한다. */
  private static String bodyWithNickname(String nickname) {
    return "{\"nickname\":\"%s\",\"gender\":\"MALE\",\"countryCode\":\"KR\"}".formatted(nickname);
  }

  private MvcTestResult getProfile() {
    return mvc.get().uri("/v1/users/me/profile").header(HEADER, String.valueOf(USER_ID)).exchange();
  }

  private MvcTestResult updateProfile(String body) {
    return mvc.put()
        .uri("/v1/users/me/profile")
        .header(HEADER, String.valueOf(USER_ID))
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private static String bodyOf(MvcTestResult result) {
    try {
      return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    } catch (UnsupportedEncodingException e) {
      throw new IllegalStateException(e);
    }
  }

  private void assertBadRequest(MvcTestResult result) {
    assertThat(result)
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
  }

  private void assertUnauthenticated(MvcTestResult result) {
    assertThat(result)
        .hasStatus(HttpStatus.UNAUTHORIZED)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("unauthenticated");
  }
}
