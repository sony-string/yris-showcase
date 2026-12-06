package com.yris.core.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;

import com.yris.core.auth.dto.interdomain.command.OAuthCallbackCommand;
import com.yris.core.auth.dto.interdomain.result.OAuthCallbackResult;
import com.yris.core.common.AuthProvider;
import com.yris.core.common.token.RefreshTokenProvider;
import com.yris.core.common.token.TicketClaims;
import com.yris.core.common.token.TicketProvider;
import com.yris.core.common.token.TicketPurpose;
import com.yris.core.common.token.TokenProperties;
import com.yris.core.policy.dto.interdomain.result.ConsentEvaluationResult;
import com.yris.core.policy.service.PolicyService;
import com.yris.core.users.dto.interdomain.command.SyncProfileCommand;
import com.yris.core.users.dto.interdomain.result.AccountResult;
import com.yris.core.users.service.UserService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * 콜백이 이메일 인증 여부를 어디로 넘기는지와, 로그인 동기화 실패가 로그인을 막지 않는다는 것.
 *
 * <p>티켓·RT 제공자는 진짜를 쓴다 — 가입 티켓에 인증 여부가 실렸는지는 복호해 봐야 안다. DB를 만지는 협력자와 provider 어댑터만 mock한다.
 */
@ExtendWith(MockitoExtension.class)
class OAuthLoginServiceTest {

  private static final Instant NOW = Instant.parse("2026-09-15T00:00:00Z");
  private static final String STATE = "test-oauth-state-value";
  private static final OAuthProfile PROFILE =
      new OAuthProfile("google-sub-1", "김영표", "member@example.com", true, "https://cdn.example/p.png");
  private static final AccountResult MEMBER =
      new AccountResult(42L, UUID.fromString("0197f9a0-0000-7000-8000-000000000042"));

  @Mock private OAuthProviderAdapter adapter;
  @Mock private UserService userService;
  @Mock private PolicyService policyService;

  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
  private final TokenProperties tokenProperties =
      new TokenProperties(
          "access-signing-secret-for-unit-test",
          "refresh-signing-secret-for-unit-test",
          "ticket-secret-for-unit-test",
          Duration.ofMinutes(10),
          Duration.ofDays(14),
          Duration.ofMinutes(10));
  private final TicketProvider ticketProvider = new TicketProvider(tokenProperties, clock);

  private OAuthLoginService service;

  @BeforeEach
  void setUp() {
    given(adapter.provider()).willReturn(AuthProvider.GOOGLE);
    given(adapter.fetchProfile("code")).willReturn(PROFILE);
    service =
        new OAuthLoginService(
            List.of(adapter),
            userService,
            policyService,
            ticketProvider,
            new RefreshTokenProvider(tokenProperties, clock),
            new OAuthProperties("http://localhost:5173", Map.of()));
  }

  @Nested
  @DisplayName("신규 분기")
  class NewAccount {

    @Test
    @DisplayName("userinfo의 이메일 인증 여부를 가입 티켓에 싣는다")
    void carriesEmailVerifiedInTicket() {
      given(userService.findActiveAccount(any())).willReturn(Optional.empty());

      OAuthCallbackResult result = service.callback(callback());

      assertThat(result.outcome()).isEqualTo(OAuthCallbackResult.Outcome.CONSENT_REQUIRED);
      assertThat(ticketProvider.decrypt(result.ticket(), TicketPurpose.SIGNUP))
          .get()
          .extracting(TicketClaims::emailVerified)
          .isEqualTo(true);
    }
  }

  @Nested
  @DisplayName("즉시 로그인")
  class ImmediateLogin {

    @Test
    @DisplayName("이메일 인증 여부를 로그인 동기화에 넘긴다")
    void passesEmailVerifiedToSync() {
      givenSatisfiedMember();

      service.callback(callback());

      verify(userService)
          .syncProfile(
              new SyncProfileCommand(
                  42L, "김영표", "member@example.com", true, "https://cdn.example/p.png"));
    }

    @Test
    @DisplayName("동기화가 실패해도 로그인하고 RT를 낸다")
    void logsInEvenWhenSyncFails() {
      givenSatisfiedMember();
      willThrow(new DataIntegrityViolationException("이메일 행 저장 실패"))
          .given(userService)
          .syncProfile(any());

      OAuthCallbackResult result = service.callback(callback());

      assertThat(result.outcome()).isEqualTo(OAuthCallbackResult.Outcome.LOGGED_IN);
      assertThat(result.refreshToken()).isNotBlank();
      assertThat(result.redirectUri()).hasToString("http://localhost:5173/");
    }
  }

  private void givenSatisfiedMember() {
    given(userService.findActiveAccount(any())).willReturn(Optional.of(MEMBER));
    given(policyService.evaluateConsent(any())).willReturn(ConsentEvaluationResult.satisfied());
  }

  private static OAuthCallbackCommand callback() {
    return new OAuthCallbackCommand(AuthProvider.GOOGLE, "code", STATE, STATE);
  }
}
