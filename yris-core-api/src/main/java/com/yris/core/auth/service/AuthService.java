package com.yris.core.auth.service;

import com.yris.core.auth.dto.interdomain.command.LogoutCommand;
import com.yris.core.auth.dto.interdomain.command.ReconsentCommand;
import com.yris.core.auth.dto.interdomain.command.RefreshCommand;
import com.yris.core.auth.dto.interdomain.command.SignupCommand;
import com.yris.core.auth.dto.interdomain.command.WithdrawCommand;
import com.yris.core.auth.dto.interdomain.result.RefreshResult;
import com.yris.core.auth.dto.interdomain.result.SessionResult;
import com.yris.core.auth.exception.OnboardingTicketInvalidException;
import com.yris.core.auth.exception.ReconsentRequiredException;
import com.yris.core.auth.exception.RefreshRejectedException;
import com.yris.core.auth.exception.UnderageException;
import com.yris.core.common.Gender;
import com.yris.core.common.UserKind;
import com.yris.core.common.observability.UsageEvent;
import com.yris.core.common.observability.UsageEventType;
import com.yris.core.common.observability.UsageEvents;
import com.yris.core.common.security.AuthCookies;
import com.yris.core.common.token.AccessTokenProvider;
import com.yris.core.common.token.RefreshTokenProvider;
import com.yris.core.common.token.RefreshTokenProvider.IssuedRefreshToken;
import com.yris.core.common.token.RefreshTokenProvider.RefreshTokenClaims;
import com.yris.core.common.token.TicketClaims;
import com.yris.core.common.token.TicketProvider;
import com.yris.core.common.token.TicketPurpose;
import com.yris.core.policy.dto.interdomain.command.SubmitConsentsCommand;
import com.yris.core.policy.dto.interdomain.query.ConsentEvaluationQuery;
import com.yris.core.policy.dto.interdomain.result.ConsentEvaluationResult;
import com.yris.core.policy.service.PolicyService;
import com.yris.core.users.dto.interdomain.command.RegisterAccountCommand;
import com.yris.core.users.dto.interdomain.command.WithdrawAccountCommand;
import com.yris.core.users.dto.interdomain.result.AccountResult;
import com.yris.core.users.dto.interdomain.result.ActiveAccountKindResult;
import com.yris.core.users.service.UserService;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 동의 게이트 통과 이후의 세션 수명주기 — 가입·재동의 확정, 세션 갱신, 로그아웃, 탈퇴 (ARCH §3 auth 도메인).
 *
 * <p>이 클래스에 {@code @Transactional}이 없다: DB 쓰기 트랜잭션은 협력자({@link AccountRegistrationService}·{@code
 * PolicyService}·{@code UserService})가 각자 소유하고, 여기서는 <b>커밋 후에만</b> 토큰을 발급하고 Redis를 건드린다(SPEC §5
 * 트랜잭션 경계).
 */
@Service
@RequiredArgsConstructor
public class AuthService {

  /** 정보통신망법이 법정대리인 동의 없이 가입할 수 있는 하한으로 두는 나이다. */
  private static final int MINIMUM_AGE = 14;

  /** 만 나이의 기준일을 정하는 시간대 — 화면 검사도 같은 시간대를 쓴다. */
  private static final ZoneId SERVICE_ZONE = ZoneId.of("Asia/Seoul");

  /** 세션 갱신 사건의 결과 값 — 집계가 이 철자를 그대로 쓴다. */
  private static final String REFRESH_OK = "ok";

  private static final String REFRESH_REJECTED = "rejected";
  private static final String REFRESH_RECONSENT_REQUIRED = "reconsent_required";

  private final AccountRegistrationService accountRegistrationService;
  private final UserService userService;
  private final PolicyService policyService;
  private final AccessTokenProvider accessTokenProvider;
  private final RefreshTokenProvider refreshTokenProvider;
  private final TicketProvider ticketProvider;
  private final RefreshTokenBlacklist blacklist;
  private final AuthCookies authCookies;
  private final SignupNotifier signupNotifier;
  private final Clock clock;

  /**
   * 가입 확정 (FR-2 · SC-4) — 티켓 검증 → 만 14세 판정 → 계정·동의 한 트랜잭션 → 커밋 후 Slack 알림(SPEC-FDH-300)·RT 발급.
   *
   * <p>연령 판정이 트랜잭션 <b>앞에</b> 있는 것이 계약이다: 미달이면 되돌릴 쓰기 자체가 없어야 "입력값을 어디에도 남기지 않는다"가 성립한다.
   *
   * <p>성별을 여기서 {@code OTHER}로 채우는 것은 가입이 성별을 받지 않기 때문이다 — 프로필 행이 비어 있으면 퍼널을 중간에 그만둔 계정이 표시할 값을 잃는다.
   * 퍼널 1/2에서 고르면 저장 경로가 덮어쓴다.
   */
  public SessionResult signup(SignupCommand command) {
    TicketClaims ticket =
        ticketProvider
            .decrypt(command.ticket(), TicketPurpose.SIGNUP)
            .orElseThrow(OnboardingTicketInvalidException::new);

    SignupCommand.Profile profile = command.profile();
    requireMinimumAge(profile.birthDate());

    AccountResult account =
        accountRegistrationService.register(
            new RegisterAccountCommand(
                ticket.provider(),
                ticket.providerUserId(),
                ticket.name(),
                ticket.email(),
                ticket.emailVerified(),
                ticket.profileImageUrl(),
                new RegisterAccountCommand.Profile(
                    profile.birthDate(),
                    profile.countryCode(),
                    Gender.OTHER,
                    profile.nicknameLanguage())),
            command.consents());
    signupNotifier.signedUp();
    UsageEvents.record(
        UsageEvent.of(UsageEventType.ACCOUNT_SIGN_UP)
            .with("provider", ticket.provider().code())
            .loggedIn(true));

    return new SessionResult(refreshTokenProvider.issue(account.uid()).token());
  }

  /**
   * 만 나이 판정 — 14번째 생일 <b>다음 날</b>부터 통과다. 기준일은 서비스 표준 시간대의 오늘이다(SPEC §3.6 · SD-31).
   *
   * <p>기준일은 서울 날짜 하나인데 가입자는 어느 시간대에나 있다. 생일 당일을 통과시키면 서울보다 뒤처진 시간대(최대 21시간)에서는 아직 생일 전날인 사람이 가입한다.
   * 하루를 더하면 어느 시간대에서 시도해도 만 14세가 지난 뒤에만 통과한다.
   *
   * <p>서버가 UTC로 돌아도 기준일은 한국 날짜다. UTC로 판정하면 한국 시각 자정~오전 9시 사이에는 기준일이 하루 늦어 그만큼 더 거절당한다.
   *
   * <p>{@code plusYears}는 2월 29일생을 평년 2월 28일로 접어 주므로 윤일 예외를 따로 두지 않는다 — 그 다음 날인 3월 1일부터 통과다.
   */
  private void requireMinimumAge(LocalDate birthDate) {
    LocalDate firstEligibleDate = birthDate.plusYears(MINIMUM_AGE).plusDays(1);
    if (firstEligibleDate.isAfter(LocalDate.now(clock.withZone(SERVICE_ZONE)))) {
      throw new UnderageException();
    }
  }

  /**
   * 재동의 확정 (FR-16 · US-8.2).
   *
   * <p>티켓의 {@code pending_policies}를 믿지 않고 <b>제출 처리 시점에 재판정</b>한다 — 티켓 발급~제출 사이의 추가 개정을 잡기
   * 위해서다(ARCH §6 D-2). 또 미달이면 갱신된 티켓과 함께 403으로 되돌린다(케이스 19) — 새 메커니즘 없이 같은 형태를 되풀이한다.
   *
   * <p>동반된 구 RT를 블랙리스트에 올리는 것은 회전 의미론을 지키기 위해서다: 재동의로 새 RT를 발급하면서 옛것을 살려 두면 한 세션에 살아 있는 RT가 2장이 된다.
   */
  public SessionResult reconsent(ReconsentCommand command) {
    TicketClaims ticket =
        ticketProvider
            .decrypt(command.ticket(), TicketPurpose.RECONSENT)
            .orElseThrow(OnboardingTicketInvalidException::new);
    UUID uid = ticket.uid();
    Long userId =
        userService.resolveActiveId(uid).orElseThrow(OnboardingTicketInvalidException::new);

    ConsentEvaluationResult evaluation =
        policyService.submitConsents(
            new SubmitConsentsCommand(
                userId, PendingPolicies.toPolicyConsents(command.consents())));
    if (!evaluation.isSatisfied()) {
      throw new ReconsentRequiredException(
          PendingPolicies.from(evaluation), authCookies.ticket(reconsentTicket(uid, evaluation)));
    }

    revoke(command.refreshToken());
    return new SessionResult(refreshTokenProvider.issue(uid).token());
  }

  /**
   * 세션 갱신 게이트 (FR-16 · SC-6 · SD-14) — 회전 → 활성 검사 → 동의 버전 판정 순서다(SPEC §2).
   *
   * <p>회전이 판정보다 앞서므로 미달로 403을 낼 때도 <b>회전된 RT 쿠키를 함께 실어야</b> 한다 — 구 {@code jti}는 이미 등재됐는데 새 RT를 주지
   * 않으면 재동의를 마치기도 전에 브라우저의 RT가 죽는다.
   *
   * <p>결과(성공·거부·재동의 필요)마다 이용 사건을 한 건 남긴다. 그 밖의 예외(저장소 장애 등)는 사건 없이 그대로 전파한다.
   *
   * <p>시스템 계정(봇)은 동의 판정을 건너뛰고 AT에 {@code kind} 클레임을 싣는다(ARCH-FDH-336 LD-7). 동의 행이 없는 계정이라 판정하면 갱신마다
   * 403이 된다. 종류는 활성 검사 조회가 함께 읽는다 — 순서와 이용 사건은 회원과 같다.
   */
  public RefreshResult refresh(RefreshCommand command) {
    RefreshResult result;
    try {
      result = rotate(command);
    } catch (RefreshRejectedException rejected) {
      recordRefresh(REFRESH_REJECTED, false);
      throw rejected;
    } catch (ReconsentRequiredException reconsentRequired) {
      recordRefresh(REFRESH_RECONSENT_REQUIRED, false);
      throw reconsentRequired;
    }
    recordRefresh(REFRESH_OK, true);
    return result;
  }

  private RefreshResult rotate(RefreshCommand command) {
    RefreshTokenClaims claims =
        refreshTokenProvider
            .verify(command.refreshToken())
            .orElseThrow(() -> new RefreshRejectedException("유효하지 않은 갱신 토큰입니다."));
    if (blacklist.isBlacklisted(claims.jti())) {
      throw new RefreshRejectedException("이미 사용된 갱신 토큰입니다.");
    }

    blacklist.register(claims.jti(), claims.expiresAt());
    IssuedRefreshToken rotated = refreshTokenProvider.issue(claims.uid());

    ActiveAccountKindResult account =
        userService
            .resolveActiveAccountKind(claims.uid())
            .orElseThrow(() -> new RefreshRejectedException("사용할 수 없는 계정입니다."));

    if (account.kind() != UserKind.SYSTEM) {
      ConsentEvaluationResult evaluation =
          policyService.evaluateConsent(new ConsentEvaluationQuery(account.userId()));
      if (!evaluation.isSatisfied()) {
        throw new ReconsentRequiredException(
            PendingPolicies.from(evaluation),
            authCookies.refreshToken(rotated.token()),
            authCookies.ticket(reconsentTicket(claims.uid(), evaluation)));
      }
    }

    return new RefreshResult(
        accessTokenProvider.issue(claims.uid(), account.kind()), rotated.token());
  }

  /** 로그아웃 (NFR-5 · US-2.2) — RT가 없거나 무효여도 <b>항상 성공</b>이다. 목적이 브라우저 정리라 실패가 무의미하다(케이스 22). */
  public void logout(LogoutCommand command) {
    revoke(command.refreshToken());
  }

  /** 탈퇴 (FR-13 · US-6.1) — soft-delete 트랜잭션이 커밋된 뒤에 세션을 끊는다(§6 D-1 · SPEC §5). */
  public void withdraw(WithdrawCommand command) {
    userService.withdraw(new WithdrawAccountCommand(command.userId()));
    revoke(command.refreshToken());
  }

  private static void recordRefresh(String outcome, boolean loggedIn) {
    UsageEvents.record(
        UsageEvent.of(UsageEventType.ACCOUNT_SESSION_REFRESH)
            .with("outcome", outcome)
            .loggedIn(loggedIn));
  }

  private String reconsentTicket(UUID uid, ConsentEvaluationResult evaluation) {
    return ticketProvider.issue(TicketClaims.reconsent(uid, PendingPolicies.slugsOf(evaluation)));
  }

  private void revoke(String refreshToken) {
    Optional.ofNullable(refreshToken)
        .flatMap(refreshTokenProvider::verify)
        .ifPresent(claims -> blacklist.register(claims.jti(), claims.expiresAt()));
  }
}
