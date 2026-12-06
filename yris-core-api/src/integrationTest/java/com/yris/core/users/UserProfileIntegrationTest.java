package com.yris.core.users;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.LONG;

import com.jayway.jsonpath.JsonPath;
import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.support.GoogleOAuthStub;
import com.yris.core.users.moderation.AllowList;
import com.yris.core.users.moderation.ForbiddenWordList;
import com.yris.core.users.moderation.ReservedWordList;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 프로필 조회·저장 계약 — 계정 정보 조립, 세 항목 전체 교체, 성별·국가 필수, 코드 (재)발급, 닉네임 판정(스위치 꺼짐), 표시 반영. 스위치가 켜진 판정
 * 계약(12시간 제한·거절 시도 한도·AI)은 {@code NicknameAiIntegrationTest}가 본다.
 *
 * <p>세션을 코드로 만들지 않고 <b>실제 가입 플로를 태워</b> 얻는다(부모 클래스의 헬퍼) — 프로필 행이 가입 트랜잭션에서 이름·코드까지 갖춘 채로 생긴다는 것이 이
 * 계약의 전제라 계정을 직접 심으면 검증 대상이 통째로 빠진다.
 *
 * <p>저장 호출은 전부 200을 단언한다({@link #save}). 상태를 보지 않으면 400이 난 호출이 "코드 불변" 같은 단언을 저장 없이 통과시킨다.
 */
class UserProfileIntegrationTest extends AuthIntegrationTestSupport {

  @Autowired private ForbiddenWordList forbiddenWordList;

  @Autowired private ReservedWordList reservedWordList;

  @Autowired private AllowList allowList;

  @Autowired private StringRedisTemplate redisTemplate;

  private static final String PROFILE = "/v1/users/me/profile";

  /** 와이어의 코드 = 저장된 숫자를 6자리로 0 채운 문자열. */
  private static final String CODE_FORMAT = "^\\d{6}$";

  /** 조회 응답의 키 — 정확히 이 여섯이다. */
  private static final String[] DETAIL_KEYS = {
    "account", "birthDate", "nickname", "nicknameCode", "gender", "countryCode"
  };

  /** 저장 응답의 키 — 조회 응답에서 {@code account}만 뺀 다섯이다(LD-6). */
  private static final String[] SAVE_KEYS = {
    "birthDate", "nickname", "nicknameCode", "gender", "countryCode"
  };

  /** 판정이 차단했을 때 하나도 움직이면 안 되는 컬럼 — 저장이 일어났는지의 증거다. */
  private static final String[] MODERATION_SENSITIVE_COLUMNS = {
    "nickname", "nickname_code", "updated_at"
  };

  /** 세 항목이 전부 채워진 본문. */
  private static final String FULL_PROFILE =
      "{\"nickname\":\"냐옹\",\"gender\":\"MALE\",\"countryCode\":\"KR\"}";

  /** 판정 목록에 걸리는 닉네임 — 판정이 돌았는지를 422로 드러내는 재료다. */
  private static final String FORBIDDEN_NICKNAME = "바보짱";

  @Nested
  @DisplayName("프로필 조회")
  class Get {

    @Test
    @DisplayName("계정 정보 3종과 가입이 채운 프로필이 정확히 여섯 키로 조회된다")
    void returnsAccountAndValuesFilledOnSignup() {
      GoogleOAuthStub.profile(
          GoogleOAuthStub.currentSub(), "의현", "yris.user@example.com", "https://cdn.example/p.png");
      MvcTestResult result = getProfile(signedUpSession(), null);

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$").asMap().containsOnlyKeys(DETAIL_KEYS);
      assertThat(result).bodyJson().extractingPath("$.birthDate").isEqualTo("2001-04-16");
      assertThat(result).bodyJson().extractingPath("$.nickname").asString().isNotBlank();
      assertThat(result)
          .bodyJson()
          .extractingPath("$.nicknameCode")
          .asString()
          .matches(CODE_FORMAT);
      assertThat(result).bodyJson().extractingPath("$.gender").isEqualTo("OTHER");
      assertThat(result).bodyJson().extractingPath("$.countryCode").isEqualTo("ZZ");
    }

    @Test
    @DisplayName("account는 이름·이메일·로그인 수단 셋이고 값이 각 원천 행과 같다")
    void readsAccountFromEachSource() {
      GoogleOAuthStub.profile(
          GoogleOAuthStub.currentSub(), "의현", "yris.user@example.com", "https://cdn.example/p.png");
      String accessToken = signedUpSession();
      long userId = userId();

      MvcTestResult result = getProfile(accessToken, null);

      assertThat(result).hasStatusOk();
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
      assertThat(result).bodyJson().extractingPath("$.account.provider").isEqualTo("GOOGLE");
      // 응답 값이 우연히 맞은 것이 아니라 원천 행에서 왔다는 대조다.
      assertThat(data.userRow(userId).get("name")).isEqualTo("의현");
      assertThat(data.currentEmailRow(userId).get("email")).isEqualTo("yris.user@example.com");
      assertThat(data.credentialRow(userId).get("provider")).isEqualTo("GOOGLE");
    }

    @ParameterizedTest(name = "[{index}] {0} → {1}")
    @CsvSource({"1233, 001233", "184233, 184233"})
    @DisplayName("식별 코드는 저장된 숫자를 6자리로 0 채운 문자열이다")
    void padsCodeToSixDigits(long stored, String expected) {
      String accessToken = signedUpSession();
      jdbcTemplate.update(
          "update user_profiles set nickname_code = ? where user_id = ?", stored, userId());

      assertThat(getProfile(accessToken, null))
          .bodyJson()
          .extractingPath("$.nicknameCode")
          .isEqualTo(expected);
    }

    @Test
    @DisplayName("표시 언어·언어 출처·프로필 이미지는 응답에 없다")
    void omitsRemovedFields() {
      MvcTestResult result = getProfile(signedUpSession(), null);

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().doesNotHavePath("$.language");
      assertThat(result).bodyJson().doesNotHavePath("$.languageSource");
      assertThat(result).bodyJson().doesNotHavePath("$.profileImageUrl");
    }

    @Test
    @DisplayName("Accept-Language가 한국어든 없든 깨졌든 같은 응답이다")
    void ignoresAcceptLanguage() {
      String accessToken = signedUpSession();

      String korean = bodyOf(getProfile(accessToken, "ko-KR,ko;q=0.9"));
      String absent = bodyOf(getProfile(accessToken, null));
      String broken = bodyOf(getProfile(accessToken, "@@;q=?,,"));

      assertThat(korean).isEqualTo(absent).isEqualTo(broken);
    }

    @Test
    @DisplayName("이메일은 옛 행이 아니라 현재 행에서 읽는다")
    void readsCurrentEmailRow() {
      String accessToken = signedUpSession();
      long userId = userId();
      long credentialId = (Long) data.credentialRow(userId).get("id");
      // 옛 행을 먼저 교체 표시해야 자격 증명당 현재 행 하나를 지키는 부분 유니크 인덱스에 걸리지 않는다.
      jdbcTemplate.update(
          "update user_email set replaced_at = now() where user_id = ? and replaced_at is null",
          userId);
      data.email(userId, credentialId, "new@yris.live", true);

      assertThat(getProfile(accessToken, null))
          .bodyJson()
          .extractingPath("$.account.email")
          .isEqualTo("new@yris.live");
    }

    @Test
    @DisplayName("현재 이메일 행이 없으면 500이고 본문에 계정 정보를 싣지 않는다")
    void failsWhenCurrentEmailIsMissing() {
      String accessToken = signedUpSession();
      jdbcTemplate.update("delete from user_email where user_id = ?", userId());

      MvcTestResult result = getProfile(accessToken, null);

      // 깨진 불변식을 조용히 덮지 않는다. 사유는 서버 로그 몫이라 응답에는 싣지 않는다.
      assertThat(result).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
      assertThat(result).bodyJson().doesNotHavePath("$.account");
      assertThat(result).bodyJson().doesNotHavePath("$.detail");
      assertThat(result).bodyText().doesNotContain("김영표");
    }

    @Test
    @DisplayName("현재 이메일 행이 둘이면 아무 행이나 고르지 않고 500이다")
    void failsWhenTwoCurrentEmailsExist() {
      String accessToken = signedUpSession();
      long userId = userId();
      // 자격 증명당 현재 행은 인덱스가 하나로 막으므로, 둘을 만들려면 자격 증명이 둘이어야 한다.
      data.email(userId, data.credential(userId, "google-sub-extra"), "second@yris.live", true);

      MvcTestResult result = getProfile(accessToken, null);

      assertThat(result).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
      assertThat(result).bodyText().doesNotContain("second@yris.live");
    }

    @Test
    @DisplayName("AT가 없으면 401이다")
    void rejectsMissingToken() {
      signedUpSession();

      assertUnauthenticated(mvc.get().uri(PROFILE).exchange());
    }

    @Test
    @DisplayName("탈퇴한 계정의 AT로 오면 401이다")
    void rejectsWithdrawnAccount() {
      String accessToken = signedUpSession();
      data.withdraw(userId());

      assertUnauthenticated(getProfile(accessToken, null));
    }
  }

  @Nested
  @DisplayName("프로필 일괄 수정")
  class Replace {

    @Test
    @DisplayName("200과 저장된 프로필 다섯 키로 응답하고 재조회에 반영한다 — updated_at도 갱신된다")
    void replacesThreeFieldsAndTouchesUpdatedAt() {
      String accessToken = signedUpSession();
      Object updatedAtBefore = data.profileRow(userId()).get("updated_at");

      MvcTestResult saved = save(accessToken, FULL_PROFILE);

      assertThat(saved).bodyJson().extractingPath("$").asMap().containsOnlyKeys(SAVE_KEYS);
      assertThat(saved).bodyJson().doesNotHavePath("$.account");

      MvcTestResult result = getProfile(accessToken, null);
      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.nickname").isEqualTo("냐옹");
      assertThat(result).bodyJson().extractingPath("$.gender").isEqualTo("MALE");
      assertThat(result).bodyJson().extractingPath("$.countryCode").isEqualTo("KR");
      assertThat(data.profileRow(userId()).get("nickname_code"))
          .asInstanceOf(LONG)
          .isBetween(0L, 999_999L);

      assertThat(data.profileRow(userId()).get("updated_at")).isNotEqualTo(updatedAtBefore);
    }

    @Test
    @DisplayName("저장 응답이 저장된 행과 같다")
    void respondsWithTheSavedRow() {
      String accessToken = signedUpSession();

      String body =
          bodyOf(
              save(
                  accessToken,
                  "{\"nickname\":\"냐옹\",\"gender\":\"FEMALE\",\"countryCode\":\"ZZ\"}"));

      Map<String, Object> row = data.profileRow(userId());
      assertThat(row.get("birth_date")).hasToString(JsonPath.read(body, "$.birthDate"));
      assertThat(row.get("nickname")).isEqualTo(JsonPath.read(body, "$.nickname"));
      assertThat(row.get("gender")).isEqualTo("FEMALE").isEqualTo(JsonPath.read(body, "$.gender"));
      assertThat(row.get("country_code"))
          .isEqualTo("ZZ")
          .isEqualTo(JsonPath.read(body, "$.countryCode"));
      // 행의 코드는 숫자다 — 문자열 모양이 아니라 값으로 대조한다.
      String code = JsonPath.read(body, "$.nicknameCode");
      assertThat(code).matches(CODE_FORMAT);
      assertThat(row.get("nickname_code")).asInstanceOf(LONG).isEqualTo(Long.parseLong(code));
    }

    @Test
    @DisplayName("0으로 시작하는 코드도 저장 응답에서 6자리로 채우고 저장 뒤 조회와 같다")
    void padsCodeInSaveResponse() {
      String accessToken = signedUpSession();
      jdbcTemplate.update(
          "update user_profiles set nickname_code = 123 where user_id = ?", userId());
      String nickname = (String) data.profileRow(userId()).get("nickname");

      MvcTestResult saved = save(accessToken, profileBody(nickname, "KR"));

      assertThat(saved).bodyJson().extractingPath("$.nicknameCode").isEqualTo("000123");
      assertThat(data.profileRow(userId()).get("nickname_code")).asInstanceOf(LONG).isEqualTo(123L);
      String detail = bodyOf(getProfile(accessToken, null));
      for (String key : SAVE_KEYS) {
        assertThat(saved)
            .bodyJson()
            .extractingPath("$." + key)
            .isEqualTo(JsonPath.read(detail, "$." + key));
      }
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
    @DisplayName("성별·국가가 없거나 null·빈 문자열이면 400이고 어떤 항목도 바뀌지 않는다")
    void rejectsMissingGenderOrCountry(String body) {
      // 비우는 대신 거부한다 — 성별·국가가 빈 계정이 없다는 것을 서버가 지킨다(LD-7).
      String accessToken = signedUpSession();
      Map<String, Object> before = data.profileRow(userId());

      assertInvalidRequest(putProfile(accessToken, body));

      assertThat(data.profileRow(userId())).isEqualTo(before);
    }

    @Test
    @DisplayName("성별이 빠진 본문은 금칙어 닉네임이어도 400이다 — 판정까지 가지 않는다")
    void rejectsMissingGenderBeforeModeration() {
      // 판정이 돌았다면 422였다. 요청 검증이 판정보다 앞선다는 것을 상태 코드로 본다.
      String accessToken = signedUpSession();

      assertInvalidRequest(
          putProfile(
              accessToken,
              "{\"nickname\":\"%s\",\"countryCode\":\"KR\"}".formatted(FORBIDDEN_NICKNAME)));
    }

    @Test
    @DisplayName("생년월일·표시 언어·코드를 실어 보내도 200이고 생년월일·코드가 움직이지 않는다")
    void ignoresFieldsOutsideTheContract() {
      String accessToken = signedUpSession();
      Map<String, Object> before = data.profileRow(userId());

      // 닉네임은 저장된 값 그대로 보낸다 — 그래야 코드가 바뀌지 않는 것이 본문 무시의 증거가 된다.
      String legacyBody =
          """
          {"birthDate":"1999-12-31","nickname":"%s","language":"en",
           "nicknameCode":999999,"gender":"MALE","countryCode":"KR"}
          """
              .formatted(before.get("nickname"));
      save(accessToken, legacyBody);

      Map<String, Object> after = data.profileRow(userId());
      // 생년월일은 이 계약의 대상이 아니다 — 본문에 실려 와도 움직이지 않는다.
      assertThat(after.get("birth_date")).isEqualTo(before.get("birth_date"));
      // 코드는 서버 발급 전용이라 본문 값이 들어가지 않는다.
      assertThat(after.get("nickname_code")).isEqualTo(before.get("nickname_code"));
      assertThat(after.get("nickname")).isEqualTo(before.get("nickname"));
    }

    @Test
    @DisplayName("닉네임을 빼면 400이고 저장된 값이 움직이지 않는다")
    void rejectsBodyWithoutNickname() {
      String accessToken = signedUpSession();
      Map<String, Object> before = data.profileRow(userId());

      assertInvalidRequest(putProfile(accessToken, "{\"gender\":\"MALE\",\"countryCode\":\"KR\"}"));

      assertThat(data.profileRow(userId())).isEqualTo(before);
    }

    @ParameterizedTest(name = "[{index}] \"{0}\"")
    @ValueSource(strings = {"", "아리스 왕자", "1108"})
    @DisplayName("닉네임이 비었거나 허용 밖 문자가 있거나 숫자만이면 400이다")
    void rejectsInvalidNickname(String nickname) {
      String accessToken = signedUpSession();
      Map<String, Object> before = data.profileRow(userId());

      assertInvalidRequest(putProfile(accessToken, profileBody(nickname, "KR")));

      assertThat(data.profileRow(userId())).isEqualTo(before);
    }

    @Test
    @DisplayName("AT가 없으면 401이다")
    void rejectsMissingToken() {
      signedUpSession();

      assertUnauthenticated(
          mvc.put()
              .uri(PROFILE)
              .contentType(MediaType.APPLICATION_JSON)
              .content(FULL_PROFILE)
              .exchange());
    }
  }

  @Nested
  @DisplayName("닉네임 코드")
  class NicknameCode {

    @Test
    @DisplayName("같은 본문을 반복해도 매번 200이고 코드와 응답이 바뀌지 않는다")
    void isIdempotent() {
      String accessToken = signedUpSession();

      String first = bodyOf(save(accessToken, FULL_PROFILE));
      String issued = nicknameCodeOf(accessToken);
      String second = bodyOf(save(accessToken, FULL_PROFILE));

      assertThat(nicknameCodeOf(accessToken)).isEqualTo(issued);
      assertThat(second).isEqualTo(first);
    }

    @Test
    @DisplayName("닉네임이 바뀌면 재발급하고 국가만 바뀌면 유지한다")
    void reissuesOnlyWhenNicknameChanges() {
      String accessToken = signedUpSession();
      save(accessToken, profileBody("냐옹", "KR"));
      String issued = nicknameCodeOf(accessToken);

      // 코드에 국가가 없으니 국가를 고쳐도 맞출 것이 없다 — 남에게 알려 준 코드가 조용히 달라지지 않는다.
      save(accessToken, profileBody("냐옹", "JP"));
      assertThat(data.profileRow(userId()).get("country_code")).isEqualTo("JP");
      assertThat(nicknameCodeOf(accessToken)).isEqualTo(issued);

      save(accessToken, profileBody("야옹", "JP"));
      assertThat(nicknameCodeOf(accessToken)).matches(CODE_FORMAT).isNotEqualTo(issued);
    }

    @Test
    @DisplayName("국가 코드를 소문자로 보내도 대문자로 저장하고 코드는 건드리지 않는다")
    void normalizesCountryCode() {
      String accessToken = signedUpSession();
      save(accessToken, profileBody("냐옹", "KR"));
      String issued = nicknameCodeOf(accessToken);

      save(accessToken, profileBody("냐옹", "kr"));

      assertThat(data.profileRow(userId()).get("country_code")).isEqualTo("KR");
      assertThat(nicknameCodeOf(accessToken)).isEqualTo(issued);
    }

    @Test
    @DisplayName("두 계정이 같은 닉네임을 저장하면 둘 다 성공하고 코드만 갈린다")
    void issuesDistinctCodesForSameNickname() {
      String first = signedUpSession();
      String second = secondAccountSession();

      save(first, profileBody("냐옹", "KR"));
      save(second, profileBody("냐옹", "KR"));

      // 닉네임 자체는 중복을 허용하고 유일성은 (닉네임, 코드) 조합이 담보한다 — 충돌은 재발급으로 흡수된다.
      assertThat(data.countUsers()).isEqualTo(2);
      assertThat(nicknameCodeOf(second)).matches(CODE_FORMAT).isNotEqualTo(nicknameCodeOf(first));
    }

    @Test
    @DisplayName("저장한 이름과 새 코드가 표시 조회에도 그대로 나온다")
    void reflectsSavedValuesInDisplayContract() {
      // 헤더가 읽는 계약과 프로필 폼이 읽는 계약이 갈려 있어, 저장이 한쪽에만 닿는 사고가 조용히 지나간다.
      String accessToken = signedUpSession();
      save(accessToken, profileBody("아리스", "KR"));

      MvcTestResult result =
          mvc.get()
              .uri("/v1/users/me")
              .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
              .exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.nickname").isEqualTo("아리스");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.nicknameCode")
          .isEqualTo(nicknameCodeOf(accessToken));
    }
  }

  @Nested
  @DisplayName("닉네임 판정")
  class NicknameModeration {

    @Test
    @DisplayName("금칙어를 품은 닉네임은 422이고 본문에 걸린 낱말이 없다")
    void rejectsForbiddenNickname() {
      String accessToken = signedUpSession();

      MvcTestResult result = putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME, "KR"));

      assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
      assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("nickname-rejected");
      assertThat(result).bodyText().doesNotContain("바보");
    }

    @Test
    @DisplayName("금칙어 닉네임과 함께 바꾼 성별·국가도 하나도 반영되지 않는다")
    void rejectsForbiddenNicknameWithoutTouchingTheRow() {
      String accessToken = signedUpSession();
      save(accessToken, profileBody("냐옹", "KR"));
      Map<String, Object> before = data.profileRow(userId());

      MvcTestResult result =
          putProfile(
              accessToken,
              "{\"nickname\":\"%s\",\"gender\":\"FEMALE\",\"countryCode\":\"JP\"}"
                  .formatted(FORBIDDEN_NICKNAME));

      assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
      // 판정이 엔티티 변경 전에 나가므로 되돌릴 변경 자체가 없다 — updated_at까지 그대로다.
      assertThat(data.profileRow(userId()))
          .extractingByKeys(MODERATION_SENSITIVE_COLUMNS)
          .containsExactly(
              before.get("nickname"), before.get("nickname_code"), before.get("updated_at"));
      assertThat(data.profileRow(userId())).isEqualTo(before);
    }

    @Test
    @DisplayName("닉네임이 그대로면 판정을 부르지 않는다 — 지금은 걸리는 닉네임이어도 성별만 고쳐 저장된다")
    void skipsModerationWhenNicknameIsUnchanged() {
      // 저장 뒤 금칙어 목록이 바뀐 상황을 행으로 만든다. 판정이 돌았다면 422였다(LD-3 · PRD 비목표 7).
      String accessToken = signedUpSession();
      jdbcTemplate.update(
          "update user_profiles set nickname = ? where user_id = ?", FORBIDDEN_NICKNAME, userId());
      Object codeBefore = data.profileRow(userId()).get("nickname_code");

      save(
          accessToken,
          "{\"nickname\":\"%s\",\"gender\":\"FEMALE\",\"countryCode\":\"ZZ\"}"
              .formatted(FORBIDDEN_NICKNAME));

      Map<String, Object> after = data.profileRow(userId());
      assertThat(after.get("gender")).isEqualTo("FEMALE");
      assertThat(after.get("nickname")).isEqualTo(FORBIDDEN_NICKNAME);
      assertThat(after.get("nickname_code")).isEqualTo(codeBefore);
    }

    @Test
    @DisplayName("걸리지 않는 닉네임은 200으로 저장되고 코드가 발급된다")
    void savesCleanNickname() {
      String accessToken = signedUpSession();

      save(accessToken, profileBody("아리스", "KR"));

      assertThat(data.profileRow(userId()).get("nickname")).isEqualTo("아리스");
      assertThat(nicknameCodeOf(accessToken)).matches(CODE_FORMAT);
    }

    @Test
    @DisplayName("기동하면 세 목록(금칙어·예약어·허용)이 비어 있지 않게 올라온다")
    void loadsAllWordListsOnStartup() {
      // 목록이 비면 판정이 전부 통과가 된다 — 조용히 아무것도 막지 않는 상태다.
      assertThat(forbiddenWordList.size()).isPositive();
      assertThat(reservedWordList.size()).isPositive();
      assertThat(allowList.size()).isPositive();
    }
  }

  /**
   * AI 판정이 꺼진 기본 설정에서의 점수 행. 판정이 돌아 점수를 쓰는 쪽은 {@code NicknameAiIntegrationTest}가 본다 — 켜짐 설정이라 컨텍스트가
   * 다르다.
   */
  @Nested
  @DisplayName("닉네임 AI 점수 행 — AI 판정 꺼짐")
  class NicknameAiReviewWhileAiIsOff {

    @Test
    @DisplayName("가입이 발급한 이름은 판정하지 않으므로 점수 행이 없다")
    void signupLeavesNoRow() {
      signedUpSession();

      assertThat(data.nicknameAiReviewRow(userId())).isNull();
    }

    @Test
    @DisplayName("판정이 돌지 않은 채 닉네임을 바꾸면 옛 점수가 새 닉네임에 붙지 않게 행을 지운다")
    void deletesOldScoresOnChange() {
      String accessToken = signedUpSession();
      data.nicknameAiReview(userId(), (String) data.profileRow(userId()).get("nickname"));

      save(accessToken, profileBody("아리스", "KR"));

      assertThat(data.profileRow(userId()).get("nickname")).isEqualTo("아리스");
      assertThat(data.nicknameAiReviewRow(userId())).isNull();
    }

    @Test
    @DisplayName("같은 닉네임 재저장과 성별·국가만 바꾼 저장은 점수 행을 그대로 둔다")
    void keepsScoresWhenNicknameIsUnchanged() {
      String accessToken = signedUpSession();
      String nickname = (String) data.profileRow(userId()).get("nickname");
      data.nicknameAiReview(userId(), nickname);
      Map<String, Object> before = data.nicknameAiReviewRow(userId());

      save(accessToken, profileBody(nickname, "KR"));
      save(
          accessToken,
          "{\"nickname\":\"%s\",\"gender\":\"FEMALE\",\"countryCode\":\"JP\"}".formatted(nickname));

      assertThat(data.profileRow(userId()).get("gender")).isEqualTo("FEMALE");
      assertThat(data.nicknameAiReviewRow(userId())).isEqualTo(before);
    }

    @Test
    @DisplayName("금칙어에 걸린 시도는 점수 행을 건드리지 않는다")
    void keepsScoresWhenRejected() {
      String accessToken = signedUpSession();
      data.nicknameAiReview(userId(), (String) data.profileRow(userId()).get("nickname"));
      Map<String, Object> before = data.nicknameAiReviewRow(userId());

      assertThat(putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME, "KR")))
          .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);

      assertThat(data.nicknameAiReviewRow(userId())).isEqualTo(before);
    }
  }

  /**
   * 닉네임 판정 스위치가 꺼진 기본 설정(ARCH-FDH-327 LD-11) — 12시간 제한·거절 시도 한도·AI 판정이 모두 꺼지고 문자 검사·금칙어만 돈다. 꺼져 있어도
   * 실제로 바뀐 닉네임은 변경 횟수에 센다. 켜진 설정의 제한 계약은 {@code NicknameAiIntegrationTest}가 본다.
   */
  @Nested
  @DisplayName("닉네임 판정 스위치 꺼짐")
  class NicknameAiSwitchOff {

    @Test
    @DisplayName("[53] 12시간 제한 중·한도에 닿은 횟수여도 평범한 새 이름은 200이고 변경 횟수가 오르며 점수 행을 지우고 횟수 키는 그대로다")
    void savesWithoutLimitCooldownOrAi() {
      String accessToken = signedUpSession();
      save(accessToken, profileBody("냐옹", "KR"));
      save(accessToken, profileBody("야옹", "KR"));
      data.nicknameAiReview(userId(), "야옹");
      String key = "nickname:rejects:" + userId();
      redisTemplate.opsForValue().set(key, "10", Duration.ofMinutes(60));
      try {
        assertThat(putProfile(accessToken, profileBody("아리스", "KR"))).hasStatusOk();

        Map<String, Object> row = data.profileRow(userId());
        assertThat(row.get("nickname")).isEqualTo("아리스");
        assertThat(row.get("nickname_change_count")).isEqualTo(3);
        assertThat(data.nicknameAiReviewRow(userId())).isNull();
        assertThat(data.nicknameAiTraceRows(userId())).isEmpty();
        // 꺼진 설정은 횟수 키를 읽지도 올리지도 않는다 — 값이 그대로다.
        assertThat(redisTemplate.opsForValue().get(key)).isEqualTo("10");
      } finally {
        redisTemplate.delete(key);
      }
    }

    @Test
    @DisplayName("[54] 꺼져 있어도 금칙어는 422이고 거절 횟수 키를 만들지 않는다")
    void wordListStillRejectsWithoutCounting() {
      String accessToken = signedUpSession();

      assertThat(putProfile(accessToken, profileBody(FORBIDDEN_NICKNAME, "KR")))
          .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);

      assertThat(redisTemplate.hasKey("nickname:rejects:" + userId())).isFalse();
    }
  }

  @Nested
  @DisplayName("불변식")
  class Invariant {

    @Test
    @DisplayName("닉네임이 빈 프로필 행은 DB가 막는다")
    void rejectsProfileRowWithoutNickname() {
      // 앱에 그 경로가 없다는 것과 별개로 DB가 직접 막는다 — 롤링 배포 겹침에서 구 코드가 쓰는 창이 있다.
      // 계정당 프로필은 하나라 새 계정을 심어야 유니크 제약이 아니라 NOT NULL에 걸린다.
      Long userId =
          jdbcTemplate.queryForObject(
              """
              insert into users (uid, name, created_at, updated_at)
              values (?, '테스터', now(), now()) returning id
              """,
              Long.class,
              UUID.randomUUID());

      assertThatThrownBy(
              () ->
                  jdbcTemplate.update(
                      """
                      insert into user_profiles (user_id, birth_date, created_at, updated_at)
                      values (?, ?, now(), now())
                      """,
                      userId,
                      LocalDate.of(2001, 4, 16)))
          .hasMessageContaining("nickname");
    }
  }

  /** 최소 프로필로 가입까지 끝내고 AT를 얻는다 — 프로필 케이스 대부분의 출발점이다. */
  private String signedUpSession() {
    return authenticate(registeredSession()).accessToken();
  }

  /**
   * 두 번째 계정의 AT — 스텁의 소셜 사용자를 바꿔 가입 플로를 한 번 더 태운다.
   *
   * <p>계정을 SQL로 심지 않는 것은 AT가 필요하기 때문이다(프로필 API는 전부 AT 인증). 호출 후 {@code
   * GoogleOAuthStub.currentSub()}는 두 번째 계정을 가리키므로 첫 계정의 userId가 필요하면 이 호출 앞에서 잡아 둔다.
   */
  private String secondAccountSession() {
    GoogleOAuthStub.profile(
        "google-sub-2", "이웃사람", "neighbor@yris.live", "https://cdn.example/n.png");
    return authenticate(registeredSession()).accessToken();
  }

  private MvcTestResult getProfile(String accessToken, String acceptLanguage) {
    var request = mvc.get().uri(PROFILE).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
    if (acceptLanguage != null) {
      request = request.header(HttpHeaders.ACCEPT_LANGUAGE, acceptLanguage);
    }
    return request.exchange();
  }

  private MvcTestResult putProfile(String accessToken, String body) {
    return mvc.put()
        .uri(PROFILE)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  /** 성공해야 하는 저장 — 200을 단언한다. 400을 삼키면 뒤따르는 "불변" 단언이 저장 없이 통과한다. */
  private MvcTestResult save(String accessToken, String body) {
    MvcTestResult result = putProfile(accessToken, body);
    assertThat(result).hasStatusOk();
    return result;
  }

  private String nicknameCodeOf(String accessToken) {
    return JsonPath.read(bodyOf(getProfile(accessToken, null)), "$.nicknameCode");
  }

  /** 닉네임·국가만 흔든다 — 코드 발급 규칙만 보는 케이스들의 재료다. 성별은 필수라 고정값을 싣는다. */
  private String profileBody(String nickname, String countryCode) {
    return "{\"nickname\":\"%s\",\"gender\":\"MALE\",\"countryCode\":\"%s\"}"
        .formatted(nickname, countryCode);
  }

  private void assertInvalidRequest(MvcTestResult result) {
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

  private long userId() {
    return data.activeUserIdOf(GoogleOAuthStub.currentSub());
  }
}
