package com.yris.core.auth.dto.interdomain.command;

import com.yris.core.common.Language;
import java.time.LocalDate;
import java.util.List;

/**
 * 가입 확정 입력 (FR-2 · FR-18).
 *
 * @param ticket 가입 티켓(JWE) — 프로필 3종·provider 식별자가 이 안에 있다(ARCH §6 D-2)
 * @param consents 제출된 동의 목록 — 제출 처리 시점에 최신 버전 충족을 재판정한다
 * @param profile 본문의 생년월일과 헤더에서 해석한 값
 */
public record SignupCommand(
    String ticket, List<SubmittedConsentCommand> consents, Profile profile) {

  /**
   * 가입이 쓰는 프로필 값.
   *
   * <p>{@code countryCode}·{@code nicknameLanguage}는 본문이 아니라 {@code Accept-Language}에서 나온다. 헤더 원문이
   * 아니라 해석 결과가 실리는 것이 요점이다 — 헤더를 읽는 곳은 웹 경계 하나여야 파싱 규칙이 두 벌로 갈리지 않는다.
   *
   * <p>{@code users} 도메인의 {@code RegisterAccountCommand.Profile}과 모양이 비슷하지만 타입을 공유하지 않는다 — 방향이 다르기
   * 때문이다: 여기는 auth가 <b>받는</b> 입력이고, 타 도메인 계약으로의 변환은 auth service의 일이다(D-16 룰 ⑤).
   *
   * @param birthDate 만 14세 판정의 입력이자 유일한 본문 항목
   * @param countryCode 헤더에서 유추한 국가 2자. 유추 불가면 {@code ZZ}
   * @param nicknameLanguage 발급 이름의 언어. 저장하지 않고 발급에만 쓴다
   */
  public record Profile(LocalDate birthDate, String countryCode, Language nicknameLanguage) {}
}
