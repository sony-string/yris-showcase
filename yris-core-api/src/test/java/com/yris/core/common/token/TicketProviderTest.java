package com.yris.core.common.token;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.AuthProvider;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 티켓 발급·검증 왕복과 격리 — 케이스 36. */
class TicketProviderTest {

  private static final Instant NOW = Instant.parse("2026-07-22T00:00:00Z");
  private static final String TICKET_SECRET = "ticket-secret-for-unit-test";

  /** 티켓의 사용자 식별자도 AT·RT와 같은 {@code users.uid}다(§6 D-10). */
  private static final UUID UID = UUID.fromString("0197f9a0-0000-7000-8000-000000000007");

  private final TicketProvider provider = providerAt(NOW, TICKET_SECRET);

  @Nested
  @DisplayName("가입 티켓")
  class SignupTicket {

    @Test
    @DisplayName("암호화한 클레임을 그대로 복원한다")
    void restoresClaims() {
      String token =
          provider.issue(
              TicketClaims.signup(
                  AuthProvider.GOOGLE,
                  "google-sub-1",
                  "김영표",
                  "member@example.com",
                  true,
                  "https://cdn.example/p.png"));

      Optional<TicketClaims> restored = provider.decrypt(token, TicketPurpose.SIGNUP);

      assertThat(restored).isPresent();
      assertThat(restored.get())
          .extracting(
              TicketClaims::purpose,
              TicketClaims::provider,
              TicketClaims::providerUserId,
              TicketClaims::name,
              TicketClaims::email,
              TicketClaims::emailVerified,
              TicketClaims::profileImageUrl)
          .containsExactly(
              TicketPurpose.SIGNUP,
              AuthProvider.GOOGLE,
              "google-sub-1",
              "김영표",
              "member@example.com",
              true,
              "https://cdn.example/p.png");
    }

    @Test
    @DisplayName("직렬화된 티켓에서 프로필이 평문으로 읽히지 않는다")
    void doesNotLeakProfileInSerializedForm() {
      String token =
          provider.issue(
              TicketClaims.signup(
                  AuthProvider.GOOGLE, "google-sub-1", "김영표", "member@example.com", true, null));

      // JWE 본문이 암호화돼 있으므로 쿠키를 탈취해도 수집 정보가 읽히지 않는다(ARCH §6 D-2 이유).
      assertThat(token).doesNotContain("member@example.com");
    }
  }

  @Nested
  @DisplayName("가입 티켓의 이메일 인증 여부")
  class EmailVerifiedClaim {

    @ParameterizedTest(name = "인증 여부 {0}")
    @ValueSource(booleans = {true, false})
    void roundTrips(boolean verified) {
      String token =
          provider.issue(
              TicketClaims.signup(
                  AuthProvider.GOOGLE, "google-sub-1", "김영표", "member@example.com", verified, null));

      assertThat(provider.decrypt(token, TicketPurpose.SIGNUP))
          .get()
          .extracting(TicketClaims::emailVerified)
          .isEqualTo(verified);
    }

    @Test
    @DisplayName("클레임이 없는 옛 가입 티켓은 미인증으로 복원한다")
    void treatsMissingClaimAsUnverified() {
      // 이 클레임이 생기기 전 버전이 발급한 티켓의 모양 — 인증 여부 칸이 비어 있다.
      String token =
          provider.issue(
              new TicketClaims(
                  TicketPurpose.SIGNUP,
                  null,
                  AuthProvider.GOOGLE,
                  "google-sub-1",
                  "김영표",
                  "member@example.com",
                  null,
                  null,
                  null));

      assertThat(provider.decrypt(token, TicketPurpose.SIGNUP))
          .get()
          .extracting(TicketClaims::emailVerified)
          .isEqualTo(false);
    }

    @Test
    @DisplayName("재동의 티켓에는 인증 여부 칸이 없다")
    void leavesReconsentTicketEmpty() {
      String token = provider.issue(TicketClaims.reconsent(UID, List.of("terms")));

      assertThat(provider.decrypt(token, TicketPurpose.RECONSENT))
          .get()
          .extracting(TicketClaims::emailVerified)
          .isNull();
    }
  }

  @Nested
  @DisplayName("재동의 티켓")
  class ReconsentTicket {

    @Test
    @DisplayName("사용자와 미달 정책 목록을 복원한다")
    void restoresPendingPolicies() {
      String token = provider.issue(TicketClaims.reconsent(UID, List.of("privacy-policy")));

      Optional<TicketClaims> restored = provider.decrypt(token, TicketPurpose.RECONSENT);

      assertThat(restored).isPresent();
      assertThat(restored.get().uid()).isEqualTo(UID);
      assertThat(restored.get().pendingPolicies()).containsExactly("privacy-policy");
    }
  }

  @Nested
  @DisplayName("검증 실패")
  class Rejection {

    @Test
    @DisplayName("변조된 티켓을 거부한다")
    void rejectsTamperedTicket() {
      String token = provider.issue(TicketClaims.reconsent(UID, List.of("terms")));
      String tampered = token.substring(0, token.length() - 2) + "xy";

      assertThat(provider.decrypt(tampered, TicketPurpose.RECONSENT)).isEmpty();
    }

    @Test
    @DisplayName("다른 키로 발급된 티켓을 거부한다")
    void rejectsTicketFromAnotherKey() {
      String token =
          providerAt(NOW, "another-ticket-secret")
              .issue(TicketClaims.reconsent(UID, List.of("terms")));

      assertThat(provider.decrypt(token, TicketPurpose.RECONSENT)).isEmpty();
    }

    @Test
    @DisplayName("만료된 티켓을 거부한다")
    void rejectsExpiredTicket() {
      String token = provider.issue(TicketClaims.reconsent(UID, List.of("terms")));

      TicketProvider later = providerAt(NOW.plus(Duration.ofMinutes(11)), TICKET_SECRET);

      assertThat(later.decrypt(token, TicketPurpose.RECONSENT)).isEmpty();
    }

    @Test
    @DisplayName("용도가 다른 티켓을 거부한다")
    void rejectsMismatchedPurpose() {
      String token =
          provider.issue(
              TicketClaims.signup(
                  AuthProvider.GOOGLE, "google-sub-1", "김영표", "member@example.com", true, null));

      assertThat(provider.decrypt(token, TicketPurpose.RECONSENT)).isEmpty();
    }

    @Test
    @DisplayName("티켓이 없으면 거부한다")
    void rejectsMissingTicket() {
      assertThat(provider.decrypt(null, TicketPurpose.SIGNUP)).isEmpty();
      assertThat(provider.decrypt("  ", TicketPurpose.SIGNUP)).isEmpty();
    }
  }

  private static TicketProvider providerAt(Instant instant, String ticketSecret) {
    TokenProperties properties =
        new TokenProperties(
            "access-signing-secret-for-unit-test",
            "refresh-signing-secret-for-unit-test",
            ticketSecret,
            Duration.ofMinutes(10),
            Duration.ofDays(14),
            Duration.ofMinutes(10));
    return new TicketProvider(properties, Clock.fixed(instant, ZoneOffset.UTC));
  }
}
