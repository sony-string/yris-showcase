package com.yris.core.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.LONG;

import com.yris.core.common.security.AuthCookies;
import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.support.AuthTestData;
import com.yris.core.support.GoogleOAuthStub;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 가입 확정 — 티켓·동의·원자성과 만 14세 판정, 그리고 트랜잭션이 채우는 값들. */
class SignupIntegrationTest extends AuthIntegrationTestSupport {

  /** 발급 이름의 두 형태 — 한국어 풀은 완성형 음절만, 영어 풀은 낱말마다 첫 글자 대문자다. */
  private static final String KOREAN_NICKNAME = "^[가-힣]{2,20}$";

  private static final String ENGLISH_NICKNAME = "^[A-Z][a-z]+[A-Z][a-z]+$";

  @AfterEach
  void repair() {
    data.repairConsentInsert();
  }

  @Nested
  @DisplayName("정상 가입")
  class Success {

    @Test
    @DisplayName("계정·프로필·자격 증명·동의 이력을 한 번에 만들고 RT를 심는다")
    void createsAccountWithConsents() {
      MvcTestResult result =
          signupWithLanguage(
              signupTicket(), MINIMAL_PROFILE, "ko-KR,ko;q=0.9", "privacy-policy=1", "terms=1");

      assertThat(result).hasStatus(HttpStatus.NO_CONTENT);
      assertThat(cookieValue(result, AuthCookies.REFRESH_TOKEN)).isNotBlank();
      // 소비된 티켓은 즉시 지운다(Max-Age=0).
      assertThat(cookie(result, AuthCookies.TICKET).getMaxAge()).isZero();

      assertThat(data.countUsers()).isEqualTo(1);
      assertThat(data.countActiveCredentials()).isEqualTo(1);

      Long userId = data.activeUserIdOf(GoogleOAuthStub.currentSub());
      // uid는 가입 트랜잭션에서 서버가 발급한다 — 대외 노출 식별자라 비어 있을 수 없다(§6 D-10).
      assertThat(data.userRow(userId).get("uid")).isNotNull();

      // 활성 계정은 생성 시점에 프로필 행을 갖는다 — 편의가 아니라 불변식이다(ARCH §4).
      Map<String, Object> profile = data.profileRow(userId);
      assertThat(profile).isNotNull();
      assertThat(profile.get("birth_date")).hasToString(AuthTestData.BIRTH_DATE.toString());
      // 어느 단계에서 그만둬도 온전한 계정이 남도록 표시 이름·코드·성별·국가를 트랜잭션이 채운다.
      assertThat(profile.get("nickname")).asString().matches(KOREAN_NICKNAME);
      assertThat(profile.get("nickname_code")).asInstanceOf(LONG).isBetween(0L, 999_999L);
      assertThat(profile.get("gender")).isEqualTo("OTHER");
      assertThat(profile.get("country_code")).isEqualTo("KR");
      // 표시 언어는 저장하지 않는다 — 발급 언어를 고르는 데만 썼고, 담을 칸도 없다(V22).
      assertThat(profile).doesNotContainKey("language");

      // 동의 이력에 표시 언어는 없다 — 기록하지 않는다(ARCH §4 ⑦ · 2026-07-25 개정).
      assertThat(data.consentsOf(userId))
          .extracting(row -> row.get("slug"), row -> row.get("version"))
          .containsExactly(tuple("privacy-policy", 1), tuple("terms", 1));
    }
  }

  @Nested
  @DisplayName("계정 종류")
  class Kind {

    @Test
    @DisplayName("FDH-339 케이스 19 — OAuth 가입으로 만든 계정의 종류는 DB 기본값 MEMBER다")
    void registersMember() {
      assertThat(signup(signupTicket(), "privacy-policy=1", "terms=1"))
          .hasStatus(HttpStatus.NO_CONTENT);

      // 가입 INSERT는 kind를 싣지 않는다 — DB 기본값이 채운다(ARCH-FDH-336 §4).
      Long userId = data.activeUserIdOf(GoogleOAuthStub.currentSub());
      assertThat(data.userRow(userId).get("kind")).isEqualTo("MEMBER");
    }
  }

  @Nested
  @DisplayName("만 14세 판정")
  class MinimumAge {

    @Test
    @DisplayName("미달이면 422 underage로 끊고 어떤 행도 만들지 않는다")
    void rejectsUnderageWithoutWritingAnything() {
      MvcTestResult result = signupAt(today().minusYears(14).plusDays(1));

      assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
      assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("underage");
      // 판정이 트랜잭션 앞이라 되돌릴 쓰기 자체가 없다 — 입력값이 어디에도 남지 않는다.
      assertThat(data.countUsers()).isZero();
      assertThat(countProfiles()).isZero();
      assertThat(data.countCredentials()).isZero();
      assertThat(countConsents()).isZero();
      assertThat(data.countEmailRows()).isZero();
    }

    @Test
    @DisplayName("14번째 생일 다음 날부터 가입된다")
    void acceptsFromDayAfterFourteenthBirthday() {
      assertThat(signupAt(today().minusYears(14).minusDays(1))).hasStatus(HttpStatus.NO_CONTENT);

      assertThat(data.countUsers()).isEqualTo(1);
    }

    @Test
    @DisplayName("14번째 생일 당일은 422 underage다 — 어느 시간대에서 시도해도 만 14세가 지난 뒤여야 한다")
    void rejectsOnFourteenthBirthday() {
      assertThat(signupAt(today().minusYears(14)))
          .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("underage");
      assertThat(data.countUsers()).isZero();
    }

    @Test
    @DisplayName("미래 생년월일도 미달로 본다")
    void rejectsFutureBirthDate() {
      assertThat(signupAt(today().plusDays(1)))
          .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("underage");
    }

    /** 서버 기준일은 서울 날짜다 — 테스트도 같은 시간대에서 경계를 잡는다. */
    private LocalDate today() {
      return LocalDate.now(ZoneId.of("Asia/Seoul"));
    }

    private MvcTestResult signupAt(LocalDate birthDate) {
      return signupWithProfile(
          signupTicket(),
          "{\"birthDate\":\"%s\"}".formatted(birthDate),
          "privacy-policy=1",
          "terms=1");
    }
  }

  @Nested
  @DisplayName("요청 본문")
  class RequestBody {

    @Test
    @DisplayName("FDH-339 케이스 18 — 생년월일이 없거나 null이거나 형식이 깨지면 400이고 계정도 프로필도 만들지 않는다")
    void rejectsMalformedBirthDate() {
      // ① profile 객체 자체가 없는 경우 — 재동의와 공용 DTO라 컨트롤러가 끊는다.
      assertBadRequest(signupWithProfile(signupTicket(), null, "privacy-policy=1", "terms=1"));
      // ② 프로필은 왔지만 생년월일이 빠진 경우 — Bean Validation이 같은 400으로 잡는다.
      assertBadRequest(signupWithProfile(signupTicket(), "{}", "privacy-policy=1", "terms=1"));
      // ②' 생년월일을 null로 보낸 경우 — DB가 NULL을 받으므로(V29 · ARCH-FDH-336 LD-1) 회원 필수는 이 검사가 지킨다.
      assertBadRequest(
          signupWithProfile(signupTicket(), "{\"birthDate\":null}", "privacy-policy=1", "terms=1"));
      // ③ ISO 형식이 아닌 경우.
      assertBadRequest(
          signupWithProfile(
              signupTicket(), "{\"birthDate\":\"2001.04.16\"}", "privacy-policy=1", "terms=1"));

      assertThat(data.countUsers()).isZero();
      assertThat(countProfiles()).isZero();
    }

    @Test
    @DisplayName("계약에서 뺀 필드가 실려 와도 400 없이 무시한다")
    void ignoresFieldsOutsideTheContract() {
      // 서버 축소가 화면 개편보다 먼저 나가는 창에서 옛 동의 모달이 이 값들을 계속 보낸다.
      String legacyProfile =
          """
          {"birthDate":"2001-04-16","nickname":"직접지은이름","gender":"MALE",
           "countryCode":"JP","language":"en"}
          """;

      assertThat(
              signupWithLanguage(
                  signupTicket(), legacyProfile, "ko-KR", "privacy-policy=1", "terms=1"))
          .hasStatus(HttpStatus.NO_CONTENT);

      Map<String, Object> profile =
          data.profileRow(data.activeUserIdOf(GoogleOAuthStub.currentSub()));
      // 본문 값은 하나도 반영되지 않는다 — 이름은 발급값, 성별은 OTHER, 국가는 헤더에서 온 값이다.
      assertThat(profile.get("nickname"))
          .asString()
          .matches(KOREAN_NICKNAME)
          .isNotEqualTo("직접지은이름");
      assertThat(profile.get("gender")).isEqualTo("OTHER");
      assertThat(profile.get("country_code")).isEqualTo("KR");
    }

    @Test
    @DisplayName("헤더가 없으면 국가는 ZZ, 이름은 영어 풀에서 나온다")
    void fallsBackWithoutHeader() {
      assertThat(signup(signupTicket(), "privacy-policy=1", "terms=1"))
          .hasStatus(HttpStatus.NO_CONTENT);

      Map<String, Object> profile =
          data.profileRow(data.activeUserIdOf(GoogleOAuthStub.currentSub()));
      assertThat(profile.get("country_code")).isEqualTo("ZZ");
      assertThat(profile.get("nickname")).asString().matches(ENGLISH_NICKNAME);
    }

    private void assertBadRequest(MvcTestResult result) {
      assertThat(result)
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }
  }

  @Nested
  @DisplayName("동의 미달")
  class IncompleteConsent {

    @Test
    @DisplayName("필수 정책이 빠지면 422로 거부하고 계정을 만들지 않는다")
    void rejectsMissingPolicy() {
      MvcTestResult result = signup(signupTicket(), "privacy-policy=1");

      assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
      assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("consent-incomplete");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.pendingPolicies[0].slug")
          .isEqualTo(AuthTestData.TERMS);
      assertThat(data.countUsers()).isZero();
    }

    @Test
    @DisplayName("티켓 발급 뒤 개정되면 구 버전 제출을 최신 버전과 함께 거부한다")
    void rejectsStaleVersionAfterRevision() {
      String ticket = signupTicket();
      data.revise(AuthTestData.PRIVACY_POLICY, 2);

      MvcTestResult result = signup(ticket, "privacy-policy=1", "terms=1");

      assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.pendingPolicies[0].latestVersion")
          .isEqualTo(2);
      assertThat(data.countUsers()).isZero();
    }
  }

  @Nested
  @DisplayName("티켓")
  class Ticket {

    @Test
    @DisplayName("없거나 변조됐거나 용도가 다르면 401이다")
    void rejectsInvalidTicket() {
      assertThat(signup(null, "privacy-policy=1", "terms=1"))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("onboarding-ticket-invalid");

      String ticket = signupTicket();
      String tampered = ticket.substring(0, ticket.length() - 2) + "xy";
      assertThat(signup(tampered, "privacy-policy=1", "terms=1"))
          .hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("가입을 마친 티켓을 다시 쓰면 409다")
    void rejectsReusedTicket() {
      String ticket = signupTicket();
      assertThat(signup(ticket, "privacy-policy=1", "terms=1")).hasStatus(HttpStatus.NO_CONTENT);

      assertThat(signup(ticket, "privacy-policy=1", "terms=1"))
          .hasStatus(HttpStatus.CONFLICT)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("already-registered");
      assertThat(data.countUsers()).isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("원자성")
  class Atomicity {

    @Test
    @DisplayName("동의 이력 INSERT가 실패하면 계정도 프로필도 자격 증명도 남지 않는다")
    void rollsBackEverything() {
      String ticket = signupTicket();
      data.breakConsentInsert();

      MvcTestResult result = signup(ticket, "privacy-policy=1", "terms=1");

      // 강제한 것은 인프라 실패라 도메인 오류 코드로 매핑되지 않는다 — 이 케이스가 보는 것은 상태 코드가 아니라 롤백이다.
      assertThat(result).hasFailed();
      assertThat(data.countUsers()).isZero();
      assertThat(data.countActiveCredentials()).isZero();
      // 프로필도 같은 트랜잭션이다 — 계정 없는 프로필 행이 남으면 §4 불변식이 깨진다.
      assertThat(countProfiles()).isZero();
    }

    /**
     * 케이스 26 — 동시 가입 경합.
     *
     * <p><b>결과가 두 갈래인 것이 현재 설계다</b>(ARCH §6 D-1 · §7 리스크): credential의 활성 유니크 인덱스가 폐지되면서(탈퇴 행이 30일
     * 남아 같은 쌍이 공존해야 하므로) 유일성을 지키는 것은 가입 트랜잭션 안의 <b>애플리케이션 검사</b>뿐이다. 뒤선 요청이 앞선 요청의 커밋을 보면 409고, 검사
     * →INSERT 사이의 창에 겹쳐 들어오면 둘 다 성립한다. 그 창은 데모 규모에서 수용하기로 한 값이라 테스트가 한쪽을 단정할 수 없다.
     *
     * <p>그래서 여기서 고정하는 것은 <b>"경합이 오류나 반쪽 상태를 만들지 않는다"</b>다 — 5xx가 없고, 성립한 가입마다 계정·프로필·자격 증명·동의 이력이
     * 빠짐없이 한 벌씩 생긴다(SC-4). 순차 재사용에서 409가 나오는 것은 케이스 11이 결정적으로 덮는다.
     */
    @Test
    @DisplayName("동시 가입은 5xx 없이 끝나고 성립한 가입마다 계정 한 벌이 온전히 남는다")
    void concurrentSignupsNeverLeaveHalfState() throws Exception {
      String ticket = signupTicket();

      List<Integer> statuses;
      try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
        Callable<Integer> attempt =
            () -> signup(ticket, "privacy-policy=1", "terms=1").getResponse().getStatus();
        List<Future<Integer>> futures = executor.invokeAll(List.of(attempt, attempt));
        statuses = List.of(futures.get(0).get(), futures.get(1).get());
      }

      assertThat(statuses)
          .as("경합의 두 갈래 — 검사가 이기면 409, 창이 열리면 양쪽 성립(ARCH §6 D-1)")
          .containsAnyOf(HttpStatus.NO_CONTENT.value())
          .allMatch(
              status ->
                  status == HttpStatus.NO_CONTENT.value() || status == HttpStatus.CONFLICT.value());

      int accounts = data.countUsers();
      assertThat(accounts).isBetween(1, 2);
      assertThat(data.countActiveCredentials()).isEqualTo(accounts);
      assertThat(countProfiles()).isEqualTo(accounts);
      assertThat(countConsents()).isEqualTo(accounts * 2);
    }
  }

  /** {@code user_profiles} 행 수 — 픽스처에 없는 조회라 여기서 센다(가입 롤백 확인용). */
  private int countProfiles() {
    return jdbcTemplate.queryForObject("select count(*) from user_profiles", Integer.class);
  }

  /** 동의 이력 행 수 — 가입 한 벌은 필수 정책 2종의 이력을 갖는다(SC-4). */
  private int countConsents() {
    return jdbcTemplate.queryForObject("select count(*) from user_policy_consent", Integer.class);
  }
}
