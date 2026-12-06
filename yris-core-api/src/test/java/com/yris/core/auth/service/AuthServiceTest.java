package com.yris.core.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import com.nimbusds.jwt.SignedJWT;
import com.yris.core.auth.dto.interdomain.command.LogoutCommand;
import com.yris.core.auth.dto.interdomain.command.ReconsentCommand;
import com.yris.core.auth.dto.interdomain.command.RefreshCommand;
import com.yris.core.auth.dto.interdomain.command.SignupCommand;
import com.yris.core.auth.dto.interdomain.command.SubmittedConsentCommand;
import com.yris.core.auth.dto.interdomain.command.WithdrawCommand;
import com.yris.core.auth.dto.interdomain.result.RefreshResult;
import com.yris.core.auth.dto.interdomain.result.SessionResult;
import com.yris.core.auth.exception.OnboardingTicketInvalidException;
import com.yris.core.auth.exception.PendingPolicy;
import com.yris.core.auth.exception.ReconsentRequiredException;
import com.yris.core.auth.exception.RefreshRejectedException;
import com.yris.core.auth.exception.UnderageException;
import com.yris.core.common.AuthProvider;
import com.yris.core.common.Gender;
import com.yris.core.common.Language;
import com.yris.core.common.UserKind;
import com.yris.core.common.security.AuthCookies;
import com.yris.core.common.security.CookieProperties;
import com.yris.core.common.token.AccessTokenProvider;
import com.yris.core.common.token.GuestTokenProperties;
import com.yris.core.common.token.RefreshTokenProvider;
import com.yris.core.common.token.RefreshTokenProvider.IssuedRefreshToken;
import com.yris.core.common.token.RefreshTokenProvider.RefreshTokenClaims;
import com.yris.core.common.token.TicketClaims;
import com.yris.core.common.token.TicketProvider;
import com.yris.core.common.token.TokenProperties;
import com.yris.core.policy.dto.interdomain.query.ConsentEvaluationQuery;
import com.yris.core.policy.dto.interdomain.result.ConsentEvaluationResult;
import com.yris.core.policy.service.PolicyService;
import com.yris.core.testsupport.CapturedUsageEvents;
import com.yris.core.users.dto.interdomain.command.RegisterAccountCommand;
import com.yris.core.users.dto.interdomain.command.WithdrawAccountCommand;
import com.yris.core.users.dto.interdomain.result.AccountResult;
import com.yris.core.users.dto.interdomain.result.ActiveAccountKindResult;
import com.yris.core.users.service.UserService;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;

/**
 * 세션 수명주기의 판정 로직 — 티켓 격리와 refresh 게이트의 <b>순서</b>가 요점이다.
 *
 * <p>토큰·티켓 제공자는 mock하지 않는다: 이 서비스의 오류는 대부분 "무효한 토큰을 통과시켰는가"라 진짜 서명·암호화를 태우는 편이 검증력이 높다. 대신
 * DB·Redis를 만지는 협력자는 mock한다. AT 제공자만 진짜를 감싼 spy다 — 갱신이 계정 종류를 어떤 인자로 넘겼는지 봐야 해서다(회원 AT는 두 오버로드의 결과가
 * 같아 토큰만으로는 가를 수 없다).
 *
 * <p>가입에서 한 가지를 더 본다 — <b>티켓 신원 + 제출 프로필</b>이 손실 없이 {@code users} 계약으로 넘어가는지다(FR-18 · §6 D-11). 이
 * 서비스가 두 출처를 합치는 유일한 자리라 여기서 어긋나면 가입 트랜잭션 전체가 잘못된 값으로 커밋된다.
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

  private static final Instant NOW = Instant.parse("2026-07-22T00:00:00Z");
  private static final Long USER_ID = 42L;

  /** 토큰·티켓에 실리는 식별자 — 내부 id가 아니라 uid다(§6 D-10). */
  private static final UUID USER_UID = UUID.fromString("0197f9a0-0000-7000-8000-000000000042");

  /** 시스템 계정 S(진격봇) — 어드민이 만든 비회원 봇 계정이다(ARCH-FDH-336 §4). */
  private static final Long SYSTEM_ID = 77L;

  private static final UUID SYSTEM_UID = UUID.fromString("0199a4e7-0000-7000-8000-000000000077");

  private static final String PROVIDER_USER_ID = "google-sub-1";
  private static final String NAME = "김영표";
  private static final String EMAIL = "member@example.com";
  private static final boolean EMAIL_VERIFIED = true;
  private static final String PROFILE_IMAGE_URL = "https://cdn.yris.live/oauth.png";

  /** 가입이 쓰는 프로필 — 본문의 생년월일 하나와 헤더에서 해석한 두 값이다. */
  private static final SignupCommand.Profile PROFILE =
      new SignupCommand.Profile(LocalDate.of(2001, 4, 16), "KR", Language.KO);

  private static final List<SubmittedConsentCommand> CONSENTS =
      List.of(
          new SubmittedConsentCommand("privacy-policy", 1),
          new SubmittedConsentCommand("terms", 1));

  @Mock private AccountRegistrationService accountRegistrationService;
  @Mock private UserService userService;
  @Mock private PolicyService policyService;
  @Mock private RefreshTokenBlacklist blacklist;
  @Mock private SignupNotifier signupNotifier;

  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
  private final TokenProperties tokenProperties =
      new TokenProperties(
          "access-signing-secret-for-unit-test",
          "refresh-signing-secret-for-unit-test",
          "ticket-secret-for-unit-test",
          Duration.ofMinutes(10),
          Duration.ofDays(14),
          Duration.ofMinutes(10));

  private AccessTokenProvider accessTokenProvider;
  private RefreshTokenProvider refreshTokenProvider;
  private TicketProvider ticketProvider;
  private AuthService authService;

  @BeforeEach
  void setUp() {
    accessTokenProvider = spy(new AccessTokenProvider(tokenProperties, clock));
    refreshTokenProvider = new RefreshTokenProvider(tokenProperties, clock);
    ticketProvider = new TicketProvider(tokenProperties, clock);
    authService = authServiceAt(clock);
  }

  /** 기준 시각을 흔드는 케이스가 있어 서비스 조립을 한 곳에 모은다. */
  private AuthService authServiceAt(Clock at) {
    return new AuthService(
        accountRegistrationService,
        userService,
        policyService,
        accessTokenProvider,
        refreshTokenProvider,
        ticketProvider,
        blacklist,
        new AuthCookies(
            tokenProperties,
            new GuestTokenProperties(Duration.ofDays(14)),
            new CookieProperties(true, Duration.ofMinutes(10))),
        signupNotifier,
        at);
  }

  @Nested
  @DisplayName("티켓 검증")
  class TicketValidation {

    @Test
    @DisplayName("가입 티켓이 없으면 계정을 만들지 않고 거부한다")
    void rejectsMissingSignupTicket() {
      assertThatThrownBy(() -> authService.signup(new SignupCommand(null, CONSENTS, PROFILE)))
          .isInstanceOf(OnboardingTicketInvalidException.class);

      verify(accountRegistrationService, never()).register(any(), any());
      verify(signupNotifier, never()).signedUp();
    }

    @Test
    @DisplayName("재동의 자리에 가입 티켓을 내밀면 거부한다")
    void rejectsSignupTicketOnReconsent() {
      String signupTicket = ticketProvider.issue(signupClaims());

      assertThatThrownBy(
              () -> authService.reconsent(new ReconsentCommand(signupTicket, null, List.of())))
          .isInstanceOf(OnboardingTicketInvalidException.class);
    }
  }

  @Nested
  @DisplayName("가입 확정")
  class Signup {

    @Test
    @DisplayName("티켓의 신원과 해석한 프로필을 합쳐 계정 생성에 넘기고 RT를 낸다")
    void registersWithTicketIdentityAndResolvedProfile() {
      String ticket = ticketProvider.issue(signupClaims());
      given(accountRegistrationService.register(any(), any()))
          .willReturn(new AccountResult(USER_ID, USER_UID));

      SessionResult result = authService.signup(new SignupCommand(ticket, CONSENTS, PROFILE));

      // 신원 3종은 티켓에서, 생년월일은 본문에서, 국가·발급 언어는 헤더에서 — 세 출처가 한 계약으로 합쳐진다.
      verify(accountRegistrationService).register(registration(Gender.OTHER, "KR"), CONSENTS);
      assertThat(uidOf(result.refreshToken())).isEqualTo(USER_UID);
      verify(signupNotifier).signedUp();
    }

    @Test
    @DisplayName("성별은 언제나 그 외로 채운다")
    void fillsOtherGender() {
      // 가입이 성별을 받지 않으므로 여기가 유일한 채움 지점이다 — 퍼널 1/2에서 고르면 저장 경로가 덮어쓴다.
      String ticket = ticketProvider.issue(signupClaims());
      given(accountRegistrationService.register(any(), any()))
          .willReturn(new AccountResult(USER_ID, USER_UID));

      authService.signup(new SignupCommand(ticket, CONSENTS, PROFILE));

      verify(accountRegistrationService).register(registration(Gender.OTHER, "KR"), CONSENTS);
    }

    @Test
    @DisplayName("헤더로 국가를 못 정했으면 ZZ를 그대로 넘긴다")
    void passesUnknownCountryThrough() {
      String ticket = ticketProvider.issue(signupClaims());
      given(accountRegistrationService.register(any(), any()))
          .willReturn(new AccountResult(USER_ID, USER_UID));

      authService.signup(
          new SignupCommand(
              ticket, CONSENTS, new SignupCommand.Profile(PROFILE.birthDate(), "ZZ", Language.EN)));

      verify(accountRegistrationService)
          .register(
              new RegisterAccountCommand(
                  AuthProvider.GOOGLE,
                  PROVIDER_USER_ID,
                  NAME,
                  EMAIL,
                  EMAIL_VERIFIED,
                  PROFILE_IMAGE_URL,
                  new RegisterAccountCommand.Profile(
                      PROFILE.birthDate(), "ZZ", Gender.OTHER, Language.EN)),
              CONSENTS);
    }

    private RegisterAccountCommand registration(Gender gender, String countryCode) {
      return new RegisterAccountCommand(
          AuthProvider.GOOGLE,
          PROVIDER_USER_ID,
          NAME,
          EMAIL,
          EMAIL_VERIFIED,
          PROFILE_IMAGE_URL,
          new RegisterAccountCommand.Profile(
              PROFILE.birthDate(), countryCode, gender, PROFILE.nicknameLanguage()));
    }
  }

  @Nested
  @DisplayName("만 14세 판정")
  class MinimumAge {

    /** 서울 2026-09-17 00:30 — UTC로 보면 아직 09-16이다. */
    private static final Instant SEOUL_MIDNIGHT = Instant.parse("2026-09-16T15:30:00Z");

    @Test
    @DisplayName("14번째 생일 다음 날부터 통과한다")
    void acceptsFromDayAfterFourteenthBirthday() {
      givenRegistrationSucceeds();

      signupWith(LocalDate.of(2012, 7, 21));

      verify(accountRegistrationService).register(any(), any());
    }

    @Test
    @DisplayName("14번째 생일 당일은 422 underage다 — 서울보다 뒤처진 시간대에서는 아직 생일 전이다")
    void rejectsOnFourteenthBirthday() {
      assertThatThrownBy(() -> signupWith(LocalDate.of(2012, 7, 22)))
          .isInstanceOf(UnderageException.class);

      verify(accountRegistrationService, never()).register(any(), any());
    }

    @Test
    @DisplayName("생일 하루 전이면 422 underage로 끊고 계정을 만들지 않는다")
    void rejectsOneDayBeforeBirthday() {
      assertThatThrownBy(() -> signupWith(LocalDate.of(2012, 7, 23)))
          .isInstanceOf(UnderageException.class);

      // 판정이 트랜잭션 앞이라 되돌릴 쓰기 자체가 없다.
      verify(accountRegistrationService, never()).register(any(), any());
      verify(signupNotifier, never()).signedUp();
    }

    @Test
    @DisplayName("미래 생년월일도 미달로 본다")
    void rejectsFutureBirthDate() {
      assertThatThrownBy(() -> signupWith(LocalDate.of(2027, 1, 1)))
          .isInstanceOf(UnderageException.class);
    }

    @Test
    @DisplayName("기준일은 UTC가 아니라 서울 날짜다")
    void judgesInServiceZone() {
      // UTC로 보면 아직 09-16이라 2012-09-16생은 생일 당일(미달)이지만, 서울은 이미 09-17이라
      // 생일 다음 날이고 통과다.
      AuthService atSeoulMidnight = authServiceAt(Clock.fixed(SEOUL_MIDNIGHT, ZoneOffset.UTC));
      givenRegistrationSucceeds();

      atSeoulMidnight.signup(
          new SignupCommand(
              ticketProvider.issue(signupClaims()),
              CONSENTS,
              new SignupCommand.Profile(LocalDate.of(2012, 9, 16), "KR", Language.KO)));

      verify(accountRegistrationService).register(any(), any());
    }

    @Test
    @DisplayName("2월 29일생은 평년 2월 28일에 열네 살이 되고 3월 1일부터 가입된다")
    void foldsLeapDayBirthday() {
      // 서울 2026-02-28 00:00 — 접힌 생일 당일이라 아직 미달이다.
      AuthService onFoldedBirthday =
          authServiceAt(Clock.fixed(Instant.parse("2026-02-27T15:00:00Z"), ZoneOffset.UTC));
      assertThatThrownBy(
              () ->
                  onFoldedBirthday.signup(
                      new SignupCommand(
                          ticketProvider.issue(signupClaims()),
                          CONSENTS,
                          new SignupCommand.Profile(LocalDate.of(2012, 2, 29), "KR", Language.KO))))
          .isInstanceOf(UnderageException.class);

      // 서울 2026-03-01 00:00 — 다음 날이라 통과다.
      AuthService onDayAfter =
          authServiceAt(Clock.fixed(Instant.parse("2026-02-28T15:00:00Z"), ZoneOffset.UTC));
      givenRegistrationSucceeds();

      onDayAfter.signup(
          new SignupCommand(
              ticketProvider.issue(signupClaims()),
              CONSENTS,
              new SignupCommand.Profile(LocalDate.of(2012, 2, 29), "KR", Language.KO)));

      verify(accountRegistrationService).register(any(), any());
    }

    private void givenRegistrationSucceeds() {
      given(accountRegistrationService.register(any(), any()))
          .willReturn(new AccountResult(USER_ID, USER_UID));
    }

    private void signupWith(LocalDate birthDate) {
      authService.signup(
          new SignupCommand(
              ticketProvider.issue(signupClaims()),
              CONSENTS,
              new SignupCommand.Profile(birthDate, "KR", Language.KO)));
    }
  }

  @Nested
  @DisplayName("재동의 확정")
  class Reconsent {

    @Test
    @DisplayName("동의가 채워지면 동반된 구 RT를 등재하고 새 RT를 낸다")
    void revokesCompanionTokenAndIssuesNewOne() {
      String ticket = reconsentTicket();
      IssuedRefreshToken companion = refreshTokenProvider.issue(USER_UID);
      given(userService.resolveActiveId(USER_UID)).willReturn(Optional.of(USER_ID));
      given(policyService.submitConsents(any())).willReturn(ConsentEvaluationResult.satisfied());

      SessionResult result =
          authService.reconsent(new ReconsentCommand(ticket, companion.token(), CONSENTS));

      // 옛 RT를 살려 두면 한 세션에 살아 있는 RT가 2장이 된다(회전 의미론).
      verify(blacklist).register(companion.jti(), companion.expiresAt());
      assertThat(result.refreshToken()).isNotEqualTo(companion.token());
      assertThat(uidOf(result.refreshToken())).isEqualTo(USER_UID);
    }

    @Test
    @DisplayName("티켓 사용자가 탈퇴했으면 동의를 기록하지 않고 거부한다")
    void rejectsWithdrawnTicketOwner() {
      String ticket = reconsentTicket();
      given(userService.resolveActiveId(USER_UID)).willReturn(Optional.empty());

      assertThatThrownBy(() -> authService.reconsent(new ReconsentCommand(ticket, null, CONSENTS)))
          .isInstanceOf(OnboardingTicketInvalidException.class);

      verify(policyService, never()).submitConsents(any());
    }

    @Test
    @DisplayName("제출 시점 재판정이 미달이면 갱신된 티켓과 함께 되돌린다")
    void returnsRenewedTicketWhenStillPending() {
      String ticket = reconsentTicket();
      IssuedRefreshToken companion = refreshTokenProvider.issue(USER_UID);
      given(userService.resolveActiveId(USER_UID)).willReturn(Optional.of(USER_ID));
      given(policyService.submitConsents(any()))
          .willReturn(
              new ConsentEvaluationResult(
                  List.of(new ConsentEvaluationResult.PendingPolicy("terms", 3))));

      ReconsentRequiredException thrown =
          catchThrowableOfType(
              ReconsentRequiredException.class,
              () ->
                  authService.reconsent(new ReconsentCommand(ticket, companion.token(), CONSENTS)));

      assertThat(thrown.extensions())
          .containsEntry("pendingPolicies", List.of(new PendingPolicy("terms", 3)));
      assertThat(thrown.responseHeaders().get(HttpHeaders.SET_COOKIE))
          .hasSize(1)
          .allSatisfy(cookie -> assertThat(cookie).startsWith("yris_ticket="));
      // 로그인이 성립하지 않았으므로 동반된 RT는 살아 있어야 한다.
      verify(blacklist, never()).register(any(), any());
    }
  }

  @Nested
  @DisplayName("세션 갱신")
  class Refresh {

    @Test
    @DisplayName("회전한 RT와 AT를 함께 낸다")
    void rotatesAndIssuesAccessToken() {
      IssuedRefreshToken current = refreshTokenProvider.issue(USER_UID);
      given(blacklist.isBlacklisted(current.jti())).willReturn(false);
      givenActiveMember();
      given(policyService.evaluateConsent(any())).willReturn(ConsentEvaluationResult.satisfied());

      RefreshResult result = authService.refresh(new RefreshCommand(current.token()));

      verify(blacklist).register(current.jti(), current.expiresAt());
      assertThat(result.refreshToken()).isNotEqualTo(current.token());
      assertThat(accessTokenProvider.verify(result.accessToken())).contains(USER_UID);
    }

    @Test
    @DisplayName("이미 등재된 RT는 회전 없이 거부한다")
    void rejectsBlacklistedToken() {
      IssuedRefreshToken current = refreshTokenProvider.issue(USER_UID);
      given(blacklist.isBlacklisted(current.jti())).willReturn(true);

      assertThatThrownBy(() -> authService.refresh(new RefreshCommand(current.token())))
          .isInstanceOf(RefreshRejectedException.class);

      verify(blacklist, never()).register(any(), any());
    }

    @Test
    @DisplayName("탈퇴 계정이면 동의 판정까지 가지 않고 거부한다")
    void rejectsWithdrawnAccount() {
      IssuedRefreshToken current = refreshTokenProvider.issue(USER_UID);
      given(blacklist.isBlacklisted(current.jti())).willReturn(false);
      given(userService.resolveActiveAccountKind(USER_UID)).willReturn(Optional.empty());

      assertThatThrownBy(() -> authService.refresh(new RefreshCommand(current.token())))
          .isInstanceOf(RefreshRejectedException.class);

      verify(policyService, never()).evaluateConsent(any());
    }

    @Test
    @DisplayName("동의가 미달이면 회전된 RT와 재동의 티켓을 함께 돌려준다")
    void returnsRotatedTokenAndTicketWhenConsentIsStale() {
      IssuedRefreshToken current = refreshTokenProvider.issue(USER_UID);
      given(blacklist.isBlacklisted(current.jti())).willReturn(false);
      givenActiveMember();
      given(policyService.evaluateConsent(any()))
          .willReturn(
              new ConsentEvaluationResult(
                  List.of(new ConsentEvaluationResult.PendingPolicy("privacy-policy", 2))));

      ReconsentRequiredException thrown =
          catchThrowableOfType(
              ReconsentRequiredException.class,
              () -> authService.refresh(new RefreshCommand(current.token())));

      assertThat(thrown.extensions())
          .containsEntry("pendingPolicies", List.of(new PendingPolicy("privacy-policy", 2)));
      // 회전이 판정보다 앞서므로, 새 RT를 함께 주지 않으면 브라우저의 RT가 재동의 전에 죽는다.
      assertThat(thrown.responseHeaders().get(HttpHeaders.SET_COOKIE))
          .hasSize(2)
          .anySatisfy(cookie -> assertThat(cookie).startsWith("yris_rt="))
          .anySatisfy(cookie -> assertThat(cookie).startsWith("yris_ticket="));
    }

    @Test
    @DisplayName("FDH-339 케이스 9 ① — 시스템 계정이면 동의 판정 없이 kind=SYSTEM AT를 낸다")
    void skipsConsentForSystemAccount() {
      IssuedRefreshToken current = refreshTokenProvider.issue(SYSTEM_UID);
      given(blacklist.isBlacklisted(current.jti())).willReturn(false);
      givenActiveSystemAccount();

      RefreshResult result = authService.refresh(new RefreshCommand(current.token()));

      // 동의 행이 없는 계정이라 판정하면 갱신마다 403이 된다(LD-7).
      verify(policyService, never()).evaluateConsent(any());
      verify(accessTokenProvider).issue(SYSTEM_UID, UserKind.SYSTEM);
      assertThat(kindClaimOf(result.accessToken())).isEqualTo("SYSTEM");
      assertThat(accessTokenProvider.verify(result.accessToken())).contains(SYSTEM_UID);
    }

    @Test
    @DisplayName("FDH-339 케이스 9 ② — 회원이면 동의 판정을 한 번 하고 회원 AT를 낸다")
    void evaluatesConsentForMember() {
      IssuedRefreshToken current = refreshTokenProvider.issue(USER_UID);
      given(blacklist.isBlacklisted(current.jti())).willReturn(false);
      givenActiveMember();
      given(policyService.evaluateConsent(any())).willReturn(ConsentEvaluationResult.satisfied());

      RefreshResult result = authService.refresh(new RefreshCommand(current.token()));

      verify(policyService).evaluateConsent(new ConsentEvaluationQuery(USER_ID));
      verify(accessTokenProvider).issue(USER_UID, UserKind.MEMBER);
      assertThat(kindClaimOf(result.accessToken())).isNull();
    }
  }

  @Nested
  @DisplayName("세션 갱신 이용 사건")
  class RefreshUsageEvent {

    private CapturedUsageEvents events;

    @BeforeEach
    void startCapture() {
      events = CapturedUsageEvents.start();
    }

    @AfterEach
    void stopCapture() {
      events.close();
    }

    @Test
    @DisplayName("케이스 28 — 성공은 outcome=ok, logged_in=true 한 건이다")
    void recordsOk() {
      IssuedRefreshToken current = refreshTokenProvider.issue(USER_UID);
      given(blacklist.isBlacklisted(current.jti())).willReturn(false);
      givenActiveMember();
      given(policyService.evaluateConsent(any())).willReturn(ConsentEvaluationResult.satisfied());

      authService.refresh(new RefreshCommand(current.token()));

      assertThat(events.of("account.session_refresh"))
          .singleElement()
          .satisfies(
              event ->
                  assertThat(event.fields())
                      .containsEntry("outcome", "ok")
                      .containsEntry("logged_in", true));
    }

    @Test
    @DisplayName("FDH-339 케이스 13 — 시스템 계정 성공도 outcome=ok, logged_in=true 한 건이고 칸 키가 회원 성공과 같다")
    void recordsSystemAccountLikeMember() {
      IssuedRefreshToken system = refreshTokenProvider.issue(SYSTEM_UID);
      given(blacklist.isBlacklisted(any())).willReturn(false);
      givenActiveSystemAccount();
      authService.refresh(new RefreshCommand(system.token()));
      List<CapturedUsageEvents.Event> systemEvents = events.of("account.session_refresh");
      events.clear();

      IssuedRefreshToken member = refreshTokenProvider.issue(USER_UID);
      givenActiveMember();
      given(policyService.evaluateConsent(any())).willReturn(ConsentEvaluationResult.satisfied());
      authService.refresh(new RefreshCommand(member.token()));
      CapturedUsageEvents.Event memberEvent = events.of("account.session_refresh").getFirst();

      assertThat(systemEvents)
          .singleElement()
          .satisfies(
              event ->
                  assertThat(event.fields())
                      .containsEntry("outcome", "ok")
                      .containsEntry("logged_in", true)
                      .containsOnlyKeys(memberEvent.fields().keySet()));
    }

    @Test
    @DisplayName("케이스 29 — 무효·등재·비활성 거부는 각각 outcome=rejected, logged_in=false 한 건이다")
    void recordsRejections() {
      IssuedRefreshToken blacklisted = refreshTokenProvider.issue(USER_UID);
      given(blacklist.isBlacklisted(blacklisted.jti())).willReturn(true);
      IssuedRefreshToken inactive = refreshTokenProvider.issue(UUID.randomUUID());
      given(blacklist.isBlacklisted(inactive.jti())).willReturn(false);
      given(userService.resolveActiveAccountKind(any())).willReturn(Optional.empty());

      for (String token : new String[] {"not-a-token", blacklisted.token(), inactive.token()}) {
        assertThatThrownBy(() -> authService.refresh(new RefreshCommand(token)))
            .isInstanceOf(RefreshRejectedException.class);
      }

      assertThat(events.of("account.session_refresh"))
          .hasSize(3)
          .allSatisfy(
              event ->
                  assertThat(event.fields())
                      .containsEntry("outcome", "rejected")
                      .containsEntry("logged_in", false));
    }

    @Test
    @DisplayName("케이스 30 — 동의 미달은 outcome=reconsent_required 한 건이고 예외는 그대로다")
    void recordsReconsentRequired() {
      IssuedRefreshToken current = refreshTokenProvider.issue(USER_UID);
      given(blacklist.isBlacklisted(current.jti())).willReturn(false);
      givenActiveMember();
      given(policyService.evaluateConsent(any()))
          .willReturn(
              new ConsentEvaluationResult(
                  List.of(new ConsentEvaluationResult.PendingPolicy("privacy-policy", 2))));

      assertThatThrownBy(() -> authService.refresh(new RefreshCommand(current.token())))
          .isInstanceOf(ReconsentRequiredException.class);

      assertThat(events.of("account.session_refresh"))
          .singleElement()
          .satisfies(
              event ->
                  assertThat(event.fields())
                      .containsEntry("outcome", "reconsent_required")
                      .containsEntry("logged_in", false));
    }

    @Test
    @DisplayName("케이스 31 — 그 밖의 예외(저장소 장애)는 사건 없이 그대로 전파한다")
    void recordsNothingOnOtherFailures() {
      IssuedRefreshToken current = refreshTokenProvider.issue(USER_UID);
      given(blacklist.isBlacklisted(current.jti())).willThrow(new IllegalStateException("저장소 장애"));

      assertThatThrownBy(() -> authService.refresh(new RefreshCommand(current.token())))
          .isInstanceOf(IllegalStateException.class);

      assertThat(events.all()).isEmpty();
    }
  }

  @Nested
  @DisplayName("로그아웃")
  class Logout {

    @Test
    @DisplayName("RT가 없거나 무효여도 실패하지 않는다")
    void isIdempotent() {
      assertThatCode(() -> authService.logout(new LogoutCommand(null))).doesNotThrowAnyException();
      assertThatCode(() -> authService.logout(new LogoutCommand("not-a-token")))
          .doesNotThrowAnyException();

      verify(blacklist, never()).register(any(), any());
    }

    @Test
    @DisplayName("유효한 RT면 잔여 수명만큼 등재한다")
    void blacklistsValidToken() {
      IssuedRefreshToken current = refreshTokenProvider.issue(USER_UID);

      authService.logout(new LogoutCommand(current.token()));

      verify(blacklist).register(current.jti(), current.expiresAt());
    }
  }

  @Nested
  @DisplayName("탈퇴")
  class Withdraw {

    @Test
    @DisplayName("soft-delete를 맡기고 나서 세션을 끊는다")
    void withdrawsThenEndsSession() {
      IssuedRefreshToken current = refreshTokenProvider.issue(USER_UID);

      authService.withdraw(new WithdrawCommand(USER_ID, current.token()));

      verify(userService).withdraw(new WithdrawAccountCommand(USER_ID));
      verify(blacklist).register(current.jti(), current.expiresAt());
    }

    @Test
    @DisplayName("동반 RT가 없어도 탈퇴 자체는 진행한다")
    void withdrawsWithoutCompanionToken() {
      authService.withdraw(new WithdrawCommand(USER_ID, null));

      verify(userService).withdraw(new WithdrawAccountCommand(USER_ID));
      verify(blacklist, never()).register(any(), any());
    }
  }

  private static TicketClaims signupClaims() {
    return TicketClaims.signup(
        AuthProvider.GOOGLE, PROVIDER_USER_ID, NAME, EMAIL, EMAIL_VERIFIED, PROFILE_IMAGE_URL);
  }

  private String reconsentTicket() {
    return ticketProvider.issue(TicketClaims.reconsent(USER_UID, List.of("privacy-policy")));
  }

  private void givenActiveMember() {
    given(userService.resolveActiveAccountKind(USER_UID))
        .willReturn(Optional.of(new ActiveAccountKindResult(USER_ID, UserKind.MEMBER)));
  }

  private void givenActiveSystemAccount() {
    given(userService.resolveActiveAccountKind(SYSTEM_UID))
        .willReturn(Optional.of(new ActiveAccountKindResult(SYSTEM_ID, UserKind.SYSTEM)));
  }

  /** AT의 {@code kind} 클레임 — 칸이 없으면 {@code null}이다. */
  private static Object kindClaimOf(String accessToken) {
    try {
      return SignedJWT.parse(accessToken)
          .getJWTClaimsSet()
          .getClaim(AccessTokenProvider.KIND_CLAIM);
    } catch (ParseException e) {
      throw new IllegalStateException(e);
    }
  }

  private UUID uidOf(String refreshToken) {
    Optional<RefreshTokenClaims> claims = refreshTokenProvider.verify(refreshToken);
    assertThat(claims).isPresent();
    return claims.orElseThrow().uid();
  }
}
