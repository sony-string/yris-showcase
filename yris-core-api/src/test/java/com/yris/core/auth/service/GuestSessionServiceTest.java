package com.yris.core.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.nimbusds.jwt.SignedJWT;
import com.yris.core.auth.dto.interdomain.command.GuestSessionCommand;
import com.yris.core.auth.dto.interdomain.result.GuestSessionResult;
import com.yris.core.auth.exception.AgeConfirmationRequiredException;
import com.yris.core.common.Language;
import com.yris.core.common.exception.RateLimitedException;
import com.yris.core.common.ratelimit.NamedRateLimiter;
import com.yris.core.common.token.AccessTokenProvider;
import com.yris.core.common.token.GuestClaims;
import com.yris.core.common.token.GuestTokenProperties;
import com.yris.core.common.token.GuestTokenProvider;
import com.yris.core.common.token.TokenProperties;
import com.yris.core.testsupport.CapturedLogs;
import com.yris.core.users.dto.interdomain.command.IssueGuestIdentityCommand;
import com.yris.core.users.dto.interdomain.result.GuestIdentityResult;
import com.yris.core.users.service.UserProfileService;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** 비회원 토큰 발급 — 쿠키가 살아 있으면 같은 비회원, 없으면 나이 확인 뒤 새 비회원이다. */
@ExtendWith(MockitoExtension.class)
class GuestSessionServiceTest {

  private static final Instant NOW = Instant.parse("2026-10-28T00:00:00Z");

  private static final UUID EXISTING_UID = UUID.fromString("019a2b3c-0000-7000-8000-000000000077");
  private static final GuestClaims EXISTING = new GuestClaims(EXISTING_UID, "졸린고양이", "004213");

  private static final UUID NEW_UID = UUID.fromString("019a2b3c-0000-7000-8000-000000000099");

  private static final String IP = "203.0.113.7";
  private static final String USER_AGENT = "Mozilla/5.0 (test)";

  private static final TokenProperties TOKEN_PROPERTIES =
      new TokenProperties(
          "access-signing-secret-for-unit-test",
          "refresh-signing-secret-for-unit-test",
          "ticket-secret-for-unit-test",
          Duration.ofMinutes(10),
          Duration.ofDays(14),
          Duration.ofMinutes(10));

  @Mock private UserProfileService userProfileService;
  @Mock private NamedRateLimiter rateLimiter;

  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
  private final AccessTokenProvider accessTokenProvider =
      new AccessTokenProvider(TOKEN_PROPERTIES, clock);
  private final GuestTokenProvider guestTokenProvider =
      new GuestTokenProvider(
          TOKEN_PROPERTIES, new GuestTokenProperties(Duration.ofDays(14)), clock);

  private GuestSessionService service;

  @BeforeEach
  void setUp() {
    service =
        new GuestSessionService(
            userProfileService, accessTokenProvider, guestTokenProvider, rateLimiter);
  }

  @Test
  @DisplayName("만들 때 두 한도 이름이 설정에 있는지 요구한다 — 없으면 기동이 멈춘다")
  void requiresBothRulesAtStartup() {
    verify(rateLimiter)
        .requireRules(GuestSessionService.CREATE_RULE, GuestSessionService.REISSUE_RULE);
  }

  @Nested
  @DisplayName("살아 있는 비회원 쿠키")
  class LiveCookie {

    @Test
    @DisplayName("같은 번호·이름·코드로 AT와 새 쿠키를 낸다")
    void reissuesSameGuest() {
      GuestSessionResult result = service.issue(command(guestTokenProvider.issue(EXISTING), false));

      assertThat(guestTokenProvider.verify(result.guestToken())).contains(EXISTING);
      assertThat(subjectOf(result.accessToken())).isEqualTo(EXISTING_UID.toString());
      verifyNoInteractions(userProfileService);
    }

    @Test
    @DisplayName("나이 확인이 있어도 새 비회원을 만들지 않는다")
    void ignoresAgeConfirmation() {
      GuestSessionResult result = service.issue(command(guestTokenProvider.issue(EXISTING), true));

      assertThat(guestTokenProvider.verify(result.guestToken())).contains(EXISTING);
      verifyNoInteractions(userProfileService);
    }

    @Test
    @DisplayName("다시 받기 한도만 센다")
    void consumesReissueLimit() {
      service.issue(command(guestTokenProvider.issue(EXISTING), false));

      verify(rateLimiter).consume(GuestSessionService.REISSUE_RULE, IP);
      verify(rateLimiter, never()).consume(GuestSessionService.CREATE_RULE, IP);
    }

    @Test
    @DisplayName("다시 받기 한도를 넘으면 토큰을 내지 않는다")
    void stopsWhenReissueLimited() {
      willThrow(new RateLimitedException(30))
          .given(rateLimiter)
          .consume(GuestSessionService.REISSUE_RULE, IP);

      assertThatThrownBy(() -> service.issue(command(guestTokenProvider.issue(EXISTING), false)))
          .isInstanceOf(RateLimitedException.class);
    }
  }

  @Nested
  @DisplayName("쿠키가 없거나 무효")
  class NoCookie {

    @Test
    @DisplayName("나이 확인이 있으면 users가 발급한 신원으로 새 비회원을 만든다")
    void createsGuest() {
      givenNewIdentity(Language.KO);

      GuestSessionResult result = service.issue(command(null, true));

      assertThat(guestTokenProvider.verify(result.guestToken()))
          .contains(new GuestClaims(NEW_UID, "배고픈여우", "000017"));
      assertThat(subjectOf(result.accessToken())).isEqualTo(NEW_UID.toString());
      verify(rateLimiter).consume(GuestSessionService.CREATE_RULE, IP);
    }

    @Test
    @DisplayName("무효한 쿠키도 없는 것과 같다 — 나이 확인이 있으면 새로 만든다")
    void treatsInvalidCookieAsAbsent() {
      givenNewIdentity(Language.KO);

      GuestSessionResult result = service.issue(command("not-a-guest-token", true));

      assertThat(guestTokenProvider.verify(result.guestToken()).map(GuestClaims::uid))
          .contains(NEW_UID);
    }

    @Test
    @DisplayName("나이 확인이 없으면 400을 내고 만들기 한도를 쓰지 않는다")
    void requiresAgeConfirmation() {
      assertThatThrownBy(() -> service.issue(command(null, false)))
          .isInstanceOf(AgeConfirmationRequiredException.class);

      verifyNoInteractions(userProfileService);
      verify(rateLimiter, never()).consume(any(), any());
    }

    @Test
    @DisplayName("만들기 한도를 넘으면 신원을 발급하지 않는다")
    void stopsWhenCreateLimited() {
      willThrow(new RateLimitedException(600))
          .given(rateLimiter)
          .consume(GuestSessionService.CREATE_RULE, IP);

      assertThatThrownBy(() -> service.issue(command(null, true)))
          .isInstanceOf(RateLimitedException.class);
      verifyNoInteractions(userProfileService);
    }

    @Test
    @DisplayName("이름은 요청 언어로 짓는다")
    void issuesNameInRequestLanguage() {
      givenNewIdentity(Language.EN);

      service.issue(
          new GuestSessionCommand(
              null, true, Language.EN, new GuestSessionCommand.Client(IP, USER_AGENT)));

      verify(userProfileService).issueGuestIdentity(new IssueGuestIdentityCommand(Language.EN));
    }
  }

  @Nested
  @DisplayName("운영 기록")
  class OperationLog {

    @Test
    @DisplayName("새로 만들면 번호·IP·User-Agent와 created=true를 키-값 필드로 한 줄 남긴다")
    void logsCreation() {
      givenNewIdentity(Language.KO);

      try (CapturedLogs logs = CapturedLogs.of(GuestSessionService.class)) {
        service.issue(command(null, true));

        assertThat(logs.infoFields())
            .containsExactly(
                Map.of(
                    "message", "auth.guest.session",
                    "created", true,
                    "guestId", NEW_UID,
                    "clientIp", IP,
                    "userAgent", USER_AGENT));
      }
    }

    @Test
    @DisplayName("다시 받으면 created=false로 남기고 토큰·이름은 싣지 않는다")
    void logsReissueWithoutTokenOrName() {
      String cookie = guestTokenProvider.issue(EXISTING);

      try (CapturedLogs logs = CapturedLogs.of(GuestSessionService.class)) {
        service.issue(command(cookie, false));

        // 필드 전부를 맞춰 본다 — 쿠키·AT 값과 이름이 끼어들 자리가 없다.
        assertThat(logs.infoFields())
            .containsExactly(
                Map.of(
                    "message", "auth.guest.session",
                    "created", false,
                    "guestId", EXISTING_UID,
                    "clientIp", IP,
                    "userAgent", USER_AGENT));
      }
    }

    @Test
    @DisplayName("User-Agent에 다른 필드처럼 보이는 글이 있어도 userAgent 필드 안에 머물고, 256자에서 자른다")
    void keepsUserAgentInsideItsField() {
      givenNewIdentity(Language.KO);
      String forged =
          " guestId=00000000-0000-0000-0000-000000000000 created=false " + "x".repeat(300);

      try (CapturedLogs logs = CapturedLogs.of(GuestSessionService.class)) {
        service.issue(
            new GuestSessionCommand(
                null, true, Language.KO, new GuestSessionCommand.Client(IP, forged)));

        Map<String, Object> fields = logs.infoFields().getFirst();
        assertThat(fields)
            .containsEntry("guestId", NEW_UID)
            .containsEntry("created", true)
            .containsEntry("userAgent", forged.substring(0, 256));
        assertThat(fields.get("message")).isEqualTo("auth.guest.session");
      }
    }

    @Test
    @DisplayName("발급하지 못한 요청은 기록하지 않는다")
    void skipsRejectedRequest() {
      try (CapturedLogs logs = CapturedLogs.of(GuestSessionService.class)) {
        assertThatThrownBy(() -> service.issue(command(null, false)))
            .isInstanceOf(AgeConfirmationRequiredException.class);

        assertThat(logs.infos()).isEmpty();
      }
    }
  }

  /** 비회원 AT는 회원 키 검증을 통과하지 않으므로 서명 대신 클레임으로 본다 — 서명 키는 토큰 발급기 시험이 맡는다. */
  private static String subjectOf(String accessToken) {
    try {
      return SignedJWT.parse(accessToken).getJWTClaimsSet().getSubject();
    } catch (ParseException e) {
      throw new IllegalStateException(e);
    }
  }

  private void givenNewIdentity(Language language) {
    String nickname = language == Language.KO ? "배고픈여우" : "hungry-fox";
    given(userProfileService.issueGuestIdentity(any()))
        .willReturn(new GuestIdentityResult(NEW_UID, nickname, "000017"));
  }

  private static GuestSessionCommand command(String cookie, boolean ageConfirmed) {
    return new GuestSessionCommand(
        cookie, ageConfirmed, Language.KO, new GuestSessionCommand.Client(IP, USER_AGENT));
  }
}
