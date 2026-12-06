package com.yris.core.auth.service;

import com.yris.core.auth.dto.interdomain.command.OAuthCallbackCommand;
import com.yris.core.auth.dto.interdomain.command.OAuthStartCommand;
import com.yris.core.auth.dto.interdomain.result.OAuthCallbackResult;
import com.yris.core.auth.dto.interdomain.result.OAuthStartResult;
import com.yris.core.common.AuthProvider;
import com.yris.core.common.observability.UsageEvent;
import com.yris.core.common.observability.UsageEventType;
import com.yris.core.common.observability.UsageEvents;
import com.yris.core.common.token.RefreshTokenProvider;
import com.yris.core.common.token.TicketClaims;
import com.yris.core.common.token.TicketProvider;
import com.yris.core.policy.dto.interdomain.query.ConsentEvaluationQuery;
import com.yris.core.policy.dto.interdomain.result.ConsentEvaluationResult;
import com.yris.core.policy.service.PolicyService;
import com.yris.core.users.dto.interdomain.command.SyncProfileCommand;
import com.yris.core.users.dto.interdomain.query.CredentialAccountQuery;
import com.yris.core.users.dto.interdomain.result.AccountResult;
import com.yris.core.users.service.UserService;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * OAuth 시작과 콜백 3분기 (ARCH §9 ① · FR-1 · FR-4).
 *
 * <p>콜백에서 계정·토큰을 만들지 않는 두 분기(신규·동의 미달)는 중간 상태를 <b>암호화 티켓</b>에 담아 넘긴다 — 서버 측 임시 세션을 두지 않는다는 §1 무상태
 * 원칙과 Redis 격리(재발급 경로 한정)를 함께 지키기 위해서다(§6 D-2).
 *
 * <p>{@code @Transactional}이 없다: 이 경로의 DB 쓰기는 로그인 동기화(이름·사진·이메일 행) 하나뿐이고 그건 {@code UserService}가 자기
 * 트랜잭션으로 처리한다. 그래야 upsert가 실패해도 <b>로그인은 진행된다</b>(표시용 데이터라 스테일을 수용 — SPEC §5).
 */
@Slf4j
@Service
public class OAuthLoginService {

  private static final int STATE_BYTES = 32;

  private final Map<AuthProvider, OAuthProviderAdapter> adapters;
  private final UserService userService;
  private final PolicyService policyService;
  private final TicketProvider ticketProvider;
  private final RefreshTokenProvider refreshTokenProvider;
  private final OAuthProperties properties;
  private final SecureRandom random = new SecureRandom();

  public OAuthLoginService(
      List<OAuthProviderAdapter> adapters,
      UserService userService,
      PolicyService policyService,
      TicketProvider ticketProvider,
      RefreshTokenProvider refreshTokenProvider,
      OAuthProperties properties) {
    this.adapters =
        adapters.stream()
            .collect(Collectors.toMap(OAuthProviderAdapter::provider, Function.identity()));
    this.userService = userService;
    this.policyService = policyService;
    this.ticketProvider = ticketProvider;
    this.refreshTokenProvider = refreshTokenProvider;
    this.properties = properties;
  }

  /** 인가 URL과 {@code state} 난수를 만든다 — 난수의 보관은 서버가 아니라 쿠키다(무상태). */
  public OAuthStartResult start(OAuthStartCommand command) {
    byte[] bytes = new byte[STATE_BYTES];
    random.nextBytes(bytes);
    String state = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    return new OAuthStartResult(adapter(command.provider()).authorizationUri(state), state);
  }

  /**
   * 콜백 3분기.
   *
   * <p>실패는 원인을 나누지 않고 {@code /?auth=error} 하나로 착지시킨다(2b 확정) — 원인은 서버 로그로만 남기고, 계정·토큰·티켓 중 <b>무엇도
   * 만들지 않는다</b>(부분 상태 금지 — SPEC §8).
   */
  public OAuthCallbackResult callback(OAuthCallbackCommand command) {
    if (!statesMatch(command.state(), command.stateCookie())) {
      log.warn("OAuth 콜백 state 불일치 — provider={}", command.provider());
      return OAuthCallbackResult.failed(landing("error"));
    }

    OAuthProfile profile;
    try {
      profile = adapter(command.provider()).fetchProfile(command.code());
    } catch (RuntimeException e) {
      log.warn("OAuth 코드 교환·프로필 조회 실패 — provider={}", command.provider(), e);
      return OAuthCallbackResult.failed(landing("error"));
    }

    Optional<AccountResult> account =
        userService.findActiveAccount(
            new CredentialAccountQuery(command.provider(), profile.providerUserId()));
    if (account.isEmpty()) {
      // ⓑ 신규·탈퇴 후 재가입 — 계정도 토큰도 만들지 않는다(SC-4).
      String ticket =
          ticketProvider.issue(
              TicketClaims.signup(
                  command.provider(),
                  profile.providerUserId(),
                  profile.name(),
                  profile.email(),
                  profile.emailVerified(),
                  profile.profileImageUrl()));
      return OAuthCallbackResult.consentRequired(landing("consent_required"), ticket);
    }

    AccountResult member = account.get();
    ConsentEvaluationResult evaluation =
        policyService.evaluateConsent(new ConsentEvaluationQuery(member.userId()));
    if (!evaluation.isSatisfied()) {
      // ⓒ 동의 버전 미달 — 개정분 슬러그만 쿼리로 넘긴다(US-8.5). 슬러그는 비밀이 아니다.
      List<String> slugs = PendingPolicies.slugsOf(evaluation);
      String ticket = ticketProvider.issue(TicketClaims.reconsent(member.uid(), slugs));
      return OAuthCallbackResult.reconsentRequired(
          landingWithPolicies("reconsent_required", slugs), ticket);
    }

    // ⓐ 즉시 로그인 — 프로필 갱신은 best-effort다(실패해도 로그인은 진행).
    try {
      userService.syncProfile(
          new SyncProfileCommand(
              member.userId(),
              profile.name(),
              profile.email(),
              profile.emailVerified(),
              profile.profileImageUrl()));
    } catch (RuntimeException e) {
      log.warn("프로필 갱신 실패 — userId={} (스테일 표시를 수용한다)", member.userId(), e);
    }
    OAuthCallbackResult loggedIn =
        OAuthCallbackResult.loggedIn(
            landing(null), refreshTokenProvider.issue(member.uid()).token());
    UsageEvents.record(
        UsageEvent.of(UsageEventType.ACCOUNT_LOGIN)
            .with("provider", command.provider().code())
            .loggedIn(true));
    return loggedIn;
  }

  /** 상수 시간 비교 — 길이·앞자리 일치로 새는 정보를 없앤다. */
  private boolean statesMatch(String state, String stateCookie) {
    if (state == null || stateCookie == null || state.isBlank()) {
      return false;
    }
    return MessageDigest.isEqual(
        state.getBytes(StandardCharsets.UTF_8), stateCookie.getBytes(StandardCharsets.UTF_8));
  }

  private OAuthProviderAdapter adapter(AuthProvider provider) {
    OAuthProviderAdapter adapter = adapters.get(provider);
    if (adapter == null) {
      throw new IllegalStateException("어댑터가 없는 provider입니다: " + provider);
    }
    return adapter;
  }

  private URI landing(String authQuery) {
    UriComponentsBuilder builder =
        UriComponentsBuilder.fromUriString(properties.webBaseUrl()).path("/");
    if (authQuery != null) {
      builder.queryParam("auth", authQuery);
    }
    return builder.build().encode().toUri();
  }

  private URI landingWithPolicies(String authQuery, List<String> slugs) {
    return UriComponentsBuilder.fromUriString(properties.webBaseUrl())
        .path("/")
        .queryParam("auth", authQuery)
        .queryParam("policies", String.join(",", slugs))
        .build()
        .encode()
        .toUri();
  }
}
