package com.yris.cowatch.common.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.EncryptionMethod;
import com.nimbusds.jose.JWEAlgorithm;
import com.nimbusds.jose.JWEHeader;
import com.nimbusds.jose.JWEObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.DirectEncrypter;
import com.nimbusds.jwt.JWTClaimsSet;
import com.yris.cowatch.testsupport.TestTokens;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class AccessTokenVerifierTest {

  private static final UUID U1 = UUID.fromString("00000000-0000-7000-8000-000000000001");

  /**
   * core의 액세스 토큰 발급 코드와 같은 절차(로컬 기본 시크릿의 SHA-256 키, HS256, 클레임 {@code sub·iat·exp})로 한 번 만들어 박아 둔
   * 토큰. 만료는 2099년이다 — 키 유도나 검증 규칙이 core와 어긋나면 이 문자열이 떨어진다.
   */
  private static final String CORE_ACCESS_TOKEN_VECTOR =
      "eyJhbGciOiJIUzI1NiJ9"
          + ".eyJleHAiOjQwNzA5MDg4MDAsInN1YiI6IjAwMDAwMDAwLTAwMDAtNzAwMC04MDAwLTAwMDAwMDAwMDAwMSIs"
          + "ImlhdCI6MTc5MDcyNjQwMH0"
          + ".lp0Gedc4EOF7MtDA169X1DKAq8gCU4Lxwvu8R_NA7bk";

  /** 같은 절차에 {@code jti}를 더한 core 리프레시 토큰 모양 — 키가 잘못 합쳐진 최악의 경우를 흉내 내려고 같은 시크릿으로 서명했다. */
  private static final String CORE_REFRESH_TOKEN_VECTOR =
      "eyJhbGciOiJIUzI1NiJ9"
          + ".eyJzdWIiOiIwMDAwMDAwMC0wMDAwLTcwMDAtODAwMC0wMDAwMDAwMDAwMDEiLCJleHAiOjQwNzA5MDg4MDAs"
          + "ImlhdCI6MTc5MDcyNjQwMCwianRpIjoicnQtdmVjdG9yIn0"
          + ".pY6nzW3b2ziWlUpFKkk7Lm-lFjGes1auYSqr44WVOwM";

  private final AccessTokenVerifier verifier =
      new AccessTokenVerifier(TestTokens.LOCAL_SECRET, Clock.systemUTC());

  @Nested
  @DisplayName("core가 발급한 액세스 토큰")
  class CoreToken {

    @Test
    @DisplayName("같은 시크릿이면 통과하고 sub를 사용자로 꺼낸다")
    void acceptsCoreVector() {
      assertThat(verifier.verify(CORE_ACCESS_TOKEN_VECTOR))
          .contains(VerifiedAccessToken.member(U1));
    }

    @Test
    @DisplayName("테스트 도우미가 만든 토큰도 같은 규칙으로 통과한다")
    void acceptsHelperToken() {
      assertThat(verifier.verify(TestTokens.access(U1))).contains(VerifiedAccessToken.member(U1));
    }

    @Test
    @DisplayName("만료 시각이 지나면 떨어진다")
    void rejectsAfterExpiry() {
      AccessTokenVerifier inTheFuture =
          new AccessTokenVerifier(
              TestTokens.LOCAL_SECRET,
              Clock.fixed(Instant.parse("2099-01-01T00:00:01Z"), ZoneOffset.UTC));

      assertThat(inTheFuture.verify(CORE_ACCESS_TOKEN_VECTOR)).isEmpty();
    }
  }

  /**
   * 계정 종류 클레임 {@code kind} — 표시 이름의 {@code FDH-336 케이스 n}은 {@code
   * yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md} §4 케이스 표 번호다. 종류는 통과 조건이 아니고
   * 표시만 바꾼다.
   */
  @Nested
  @DisplayName("계정 종류")
  class AccountKind {

    private String withKind(Object kind) {
      return TestTokens.sign(
          TestTokens.LOCAL_SECRET,
          TestTokens.accessClaims(U1.toString(), Duration.ofMinutes(10))
              .claim("kind", kind)
              .build());
    }

    @Test
    @DisplayName("FDH-336 케이스 1 — kind가 \"SYSTEM\"인 유효 토큰은 sub를 사용자로, 시스템 계정 표시를 참으로 꺼낸다")
    void marksSystemAccount() {
      assertThat(verifier.verify(TestTokens.systemAccess(U1)))
          .contains(VerifiedAccessToken.system(U1));
    }

    @Test
    @DisplayName("FDH-336 케이스 2 — kind가 없는 core 고정 벡터는 같은 사용자에 시스템 표시가 거짓이다")
    void keepsMemberVector() {
      assertThat(verifier.verify(CORE_ACCESS_TOKEN_VECTOR))
          .hasValueSatisfying(
              verified -> {
                assertThat(verified.userId()).isEqualTo(U1);
                assertThat(verified.systemAccount()).isFalse();
              });
    }

    @ParameterizedTest(name = "kind=\"{0}\"")
    @ValueSource(strings = {"MEMBER", "system", ""})
    @DisplayName("FDH-336 케이스 3 — kind가 SYSTEM이 아닌 문자열이면 통과하고 시스템 표시는 거짓이다(대소문자 구분)")
    void treatsOtherStringsAsMember(String kind) {
      assertThat(verifier.verify(withKind(kind))).contains(VerifiedAccessToken.member(U1));
    }

    static Stream<Arguments> nonStringKinds() {
      return Stream.of(
          Arguments.of("1", 1),
          Arguments.of("true", true),
          Arguments.of("[\"SYSTEM\"]", List.of("SYSTEM")),
          Arguments.of("{\"v\":\"SYSTEM\"}", Map.of("v", "SYSTEM")));
    }

    @ParameterizedTest(name = "kind={0}")
    @MethodSource("nonStringKinds")
    @DisplayName("FDH-336 케이스 4 — kind가 문자열이 아니면 토큰을 떨어뜨리지 않고 통과시키며 시스템 표시는 거짓이다")
    void treatsNonStringAsMember(String label, Object kind) {
      assertThat(verifier.verify(withKind(kind))).contains(VerifiedAccessToken.member(U1));
    }

    static Stream<Arguments> rejectedSystemTokens() {
      Duration ttl = Duration.ofMinutes(10);
      return Stream.of(
          Arguments.of(
              "jti",
              TestTokens.sign(
                  TestTokens.LOCAL_SECRET,
                  TestTokens.accessClaims(U1.toString(), ttl)
                      .claim("kind", "SYSTEM")
                      .jwtID("rt-1")
                      .build())),
          Arguments.of(
              "purpose",
              TestTokens.sign(
                  TestTokens.LOCAL_SECRET,
                  TestTokens.accessClaims(U1.toString(), ttl)
                      .claim("kind", "SYSTEM")
                      .claim("purpose", "SIGNUP")
                      .build())),
          Arguments.of(
              "만료",
              TestTokens.sign(
                  TestTokens.LOCAL_SECRET,
                  TestTokens.accessClaims(U1.toString(), Duration.ofSeconds(-1))
                      .claim("kind", "SYSTEM")
                      .build())),
          Arguments.of(
              "다른 키 서명",
              TestTokens.sign(
                  "another-secret",
                  TestTokens.accessClaims(U1.toString(), ttl).claim("kind", "SYSTEM").build())),
          Arguments.of(
              "비정규 sub",
              TestTokens.sign(
                  TestTokens.LOCAL_SECRET,
                  TestTokens.accessClaims("1-1-1-1-1", ttl).claim("kind", "SYSTEM").build())));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedSystemTokens")
    @DisplayName("FDH-336 케이스 5 — kind가 SYSTEM이어도 jti·purpose·만료·다른 키 서명·비정규 sub면 빈 결과다")
    void keepsRejectionRules(String label, String token) {
      assertThat(verifier.verify(token)).isEmpty();
    }
  }

  @Nested
  @DisplayName("다른 종류의 토큰")
  class OtherKinds {

    @Test
    @DisplayName("jti가 있는 리프레시 토큰은 서명이 맞아도 떨어진다")
    void rejectsRefreshToken() {
      assertThat(verifier.verify(CORE_REFRESH_TOKEN_VECTOR)).isEmpty();
    }

    @Test
    @DisplayName("purpose 클레임이 있는 가입 티켓 모양은 떨어진다")
    void rejectsPurposeClaim() {
      String ticketLike =
          TestTokens.sign(
              TestTokens.LOCAL_SECRET,
              TestTokens.accessClaims(U1.toString(), Duration.ofMinutes(10))
                  .claim("purpose", "SIGNUP")
                  .build());

      assertThat(verifier.verify(ticketLike)).isEmpty();
    }

    @Test
    @DisplayName("암호화된 티켓(JWE)은 파싱에서 떨어진다")
    void rejectsEncryptedTicket() throws Exception {
      JWEObject jwe =
          new JWEObject(
              new JWEHeader(JWEAlgorithm.DIR, EncryptionMethod.A256GCM),
              new Payload("{\"sub\":\"" + U1 + "\"}"));
      jwe.encrypt(new DirectEncrypter(new byte[32]));

      assertThat(verifier.verify(jwe.serialize())).isEmpty();
    }
  }

  @Nested
  @DisplayName("규칙 위반")
  class Violations {

    @Test
    @DisplayName("이미 만료된 토큰은 떨어진다")
    void rejectsExpired() {
      String expired =
          TestTokens.sign(
              TestTokens.LOCAL_SECRET,
              TestTokens.accessClaims(U1.toString(), Duration.ofSeconds(-1)).build());

      assertThat(verifier.verify(expired)).isEmpty();
    }

    @Test
    @DisplayName("다른 시크릿으로 서명한 토큰은 떨어진다")
    void rejectsOtherSignature() {
      String forged =
          TestTokens.sign(
              "another-secret",
              TestTokens.accessClaims(U1.toString(), Duration.ofMinutes(10)).build());

      assertThat(verifier.verify(forged)).isEmpty();
    }

    @ParameterizedTest(name = "sub={0}")
    @ValueSource(strings = {"42", "not-a-uuid", "1-1-1-1-1"})
    @DisplayName("sub가 표준 UUID 표기가 아니면 떨어진다")
    void rejectsNonUuidSubject(String subject) {
      String token =
          TestTokens.sign(
              TestTokens.LOCAL_SECRET,
              TestTokens.accessClaims(subject, Duration.ofMinutes(10)).build());

      assertThat(verifier.verify(token)).isEmpty();
    }

    @ParameterizedTest(name = "토큰=\"{0}\"")
    @ValueSource(strings = {"", "  ", "abc", "a.b.c"})
    @DisplayName("토큰 모양이 아니면 떨어진다")
    void rejectsGarbage(String token) {
      assertThat(verifier.verify(token)).isEmpty();
    }

    @Test
    @DisplayName("null이면 빈 결과다")
    void rejectsNull() {
      assertThat(verifier.verify(null)).isEmpty();
    }
  }

  @Nested
  @DisplayName("비회원 토큰")
  class GuestToken {

    /**
     * core의 비회원 발급 코드({@code AccessTokenProvider#issueGuest})로 한 번 만들어 박아 둔 토큰 — 로컬 기본 시크릿에서 비회원 용도
     * 표지로 유도한 키, 만료 2099년. core 시험에도 같은 문자열이 있다 — 두 서버의 키 유도가 어긋나면 한쪽이 떨어진다.
     */
    private static final String CORE_GUEST_TOKEN_VECTOR =
        "eyJhbGciOiJIUzI1NiJ9"
            + ".eyJuaWNrbmFtZSI6IuyhuOumsOqzoOyWkeydtCIsInN1YiI6IjAwMDAwMDAwLTAwMDAtNzAwMC04"
            + "MDAwLTAwMDAwMDAwMDBhYSIsIm5pY2tuYW1lQ29kZSI6IjAwNDIxMyIsImV4cCI6NDA3MDkwODgw"
            + "MCwiaWF0Ijo0MDcwOTA4MjAwLCJraW5kIjoiR1VFU1QifQ"
            + ".w97Nt4HqUWGTuYVah2ShFnOuX43QDFrcIFU7ZQBPGKg";

    private static final UUID VECTOR_GUEST =
        UUID.fromString("00000000-0000-7000-8000-0000000000aa");

    private static JWTClaimsSet.Builder guestClaims() {
      return TestTokens.accessClaims(U1.toString(), Duration.ofMinutes(10))
          .claim("kind", "GUEST")
          .claim("nickname", "졸린고양이")
          .claim("nicknameCode", "004213");
    }

    @Test
    @DisplayName("core가 같은 시크릿으로 만든 비회원 토큰을 통과시킨다 — 키 유도 규칙이 core와 같다")
    void acceptsCoreGuestVector() {
      assertThat(verifier.verify(CORE_GUEST_TOKEN_VECTOR))
          .contains(VerifiedAccessToken.guest(VECTOR_GUEST, "졸린고양이", "004213"));
    }

    @Test
    @DisplayName("비회원 키로 서명된 kind=GUEST는 비회원으로 가르고 토큰의 이름·식별 코드를 꺼낸다")
    void extractsGuestName() {
      assertThat(verifier.verify(TestTokens.guestAccess(U1, "졸린고양이", "004213")))
          .hasValueSatisfying(
              verified -> {
                assertThat(verified).isEqualTo(VerifiedAccessToken.guest(U1, "졸린고양이", "004213"));
                assertThat(verified.guest()).isTrue();
                assertThat(verified.systemAccount()).isFalse();
                assertThat(verified.guestName().userId()).isEqualTo(U1);
              });
    }

    static Stream<Arguments> swappedKeys() {
      return Stream.of(
          Arguments.of(
              "회원 키 + kind=GUEST", TestTokens.sign(TestTokens.LOCAL_SECRET, guestClaims().build())),
          Arguments.of(
              "비회원 키 + kind 없음(회원 꼴)",
              TestTokens.signGuest(
                  TestTokens.LOCAL_SECRET,
                  TestTokens.accessClaims(U1.toString(), Duration.ofMinutes(10)).build())),
          Arguments.of(
              "비회원 키 + kind=SYSTEM",
              TestTokens.signGuest(
                  TestTokens.LOCAL_SECRET,
                  TestTokens.accessClaims(U1.toString(), Duration.ofMinutes(10))
                      .claim("kind", "SYSTEM")
                      .build())),
          Arguments.of(
              "비회원 키 + 소문자 guest",
              TestTokens.signGuest(
                  TestTokens.LOCAL_SECRET, guestClaims().claim("kind", "guest").build())),
          Arguments.of(
              "다른 시크릿의 비회원 키", TestTokens.signGuest("another-secret", guestClaims().build())));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("swappedKeys")
    @DisplayName("키와 종류가 어긋난 조합은 떨어뜨린다 — 회원 키는 회원·시스템만, 비회원 키는 비회원만")
    void rejectsSwappedKeys(String label, String token) {
      assertThat(verifier.verify(token)).isEmpty();
    }

    @Test
    @DisplayName("회원 키의 소문자 guest는 지금처럼 회원이다(대소문자 구분)")
    void lowercaseGuestOnMemberKeyIsMember() {
      String lowercase =
          TestTokens.sign(TestTokens.LOCAL_SECRET, guestClaims().claim("kind", "guest").build());

      assertThat(verifier.verify(lowercase)).contains(VerifiedAccessToken.member(U1));
    }

    static Stream<Arguments> malformedGuestTokens() {
      return Stream.of(
          Arguments.of("이름 없음", guestClaims().claim("nickname", null)),
          Arguments.of("빈 이름", guestClaims().claim("nickname", " ")),
          Arguments.of("코드 없음", guestClaims().claim("nicknameCode", null)),
          Arguments.of("코드 자리 수", guestClaims().claim("nicknameCode", "4213")),
          Arguments.of("코드가 숫자 값", guestClaims().claim("nicknameCode", 4213)),
          Arguments.of("jti", guestClaims().jwtID("rt-1")),
          Arguments.of("purpose", guestClaims().claim("purpose", "SIGNUP")),
          Arguments.of(
              "만료",
              TestTokens.accessClaims(U1.toString(), Duration.ofSeconds(-1))
                  .claim("kind", "GUEST")
                  .claim("nickname", "졸린고양이")
                  .claim("nicknameCode", "004213")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("malformedGuestTokens")
    @DisplayName("비회원 키로 서명돼도 이름·코드가 없거나 꼴이 틀리거나 jti·purpose·만료면 떨어뜨린다")
    void rejectsMalformedGuest(String label, JWTClaimsSet.Builder claims) {
      assertThat(verifier.verify(TestTokens.signGuest(TestTokens.LOCAL_SECRET, claims.build())))
          .isEmpty();
    }
  }
}
