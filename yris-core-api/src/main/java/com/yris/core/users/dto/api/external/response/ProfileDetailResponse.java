package com.yris.core.users.dto.api.external.response;

import java.time.LocalDate;

/**
 * {@code GET /v1/users/me/profile} 200 응답 — 계정 정보 3종과 프로필 5종 (ARCH-FDH-209 §5 · LD-1).
 *
 * <p>{@code account}는 이 화면이 바꾸지 못하는 값이다. 저장 응답({@link ProfileSaveResponse})에 없는 것이 그 때문이고, 두
 * record를 가른 이유도 같다(LD-6).
 *
 * <p>표시 언어·언어 출처·프로필 이미지가 없는 것이 계약이다(SD-3). 표시 언어는 브라우저 로컬 전용이라 서버가 추론해 내려 줄 자리가 없다.
 *
 * <p>{@code nicknameCode}는 저장된 숫자를 6자리로 0 채운 문자열이다({@code 184233}·{@code 000123}) — 표시용 {@code #}
 * 접두는 FE가 붙인다.
 *
 * <p>표시 조회 {@code GET /v1/users/me}(3종)와 <b>별개 계약</b>이다 — 프로필 확장이 그쪽을 건드리지 않는 것이 NFR-2다.
 */
public record ProfileDetailResponse(
    AccountResponse account,
    LocalDate birthDate,
    String nickname,
    String nicknameCode,
    String gender,
    String countryCode) {

  /**
   * 로그인 계정 정보 — 조회 전용이다.
   *
   * <p>{@code provider}는 저장 값 그대로 대문자다({@code GOOGLE}·{@code KAKAO}·{@code NAVER}). 화면이 이 값으로 표시
   * 문구를 찾는다.
   */
  public record AccountResponse(String name, String email, String provider) {}
}
