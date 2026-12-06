package com.yris.core.users.dto.interdomain.command;

import com.yris.core.common.AuthProvider;
import com.yris.core.common.Gender;
import com.yris.core.common.Language;
import java.time.LocalDate;

/**
 * 계정 생성 입력 — 가입 확정 트랜잭션의 일부다(ARCH §6 D-2 · D-11).
 *
 * <p>OAuth 3종과 이메일 인증 여부는 provider가 준 값 그대로다. 이 값들은 가입 티켓에 실려 왔고(암호화 — §6 D-2) 서버 밖에서 읽히지 않았다.
 *
 * <p>{@code profile}은 가입 동의 모달이 함께 받은 프로필 입력이다(FR-18) — {@code users}와 {@code user_profiles}가 같은
 * 트랜잭션에서 생기므로(§4 불변식) 계정 생성 입력에 함께 실린다. 생년월일 외에는 전부 null일 수 있다(SC-8).
 */
public record RegisterAccountCommand(
    AuthProvider provider,
    String providerUserId,
    String name,
    String email,
    boolean emailVerified,
    String profileImageUrl,
    Profile profile) {

  /**
   * 가입 시 프로필 행에 들어갈 값.
   *
   * <p>닉네임·코드가 없는 것이 의도다 — 서버 발급 전용이라 입력 묶음에 자리가 없다. {@code nicknameLanguage}는 저장되지 않고 <b>발급 언어를
   * 고르는 데만</b> 쓰인다.
   *
   * @param birthDate 본문에서 온 유일한 값
   * @param countryCode 헤더에서 유추한 국가 2자. 유추 불가면 {@code ZZ}
   * @param gender 가입 시점에는 언제나 {@code OTHER}다. 퍼널 1/2에서 고르면 저장 경로가 덮어쓴다
   * @param nicknameLanguage 발급 이름의 언어
   */
  public record Profile(
      LocalDate birthDate, String countryCode, Gender gender, Language nicknameLanguage) {}
}
