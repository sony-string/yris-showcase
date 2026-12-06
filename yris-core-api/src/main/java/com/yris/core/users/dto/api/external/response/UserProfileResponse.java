package com.yris.core.users.dto.api.external.response;

import com.yris.core.users.nickname.NicknameCodes;

/**
 * {@code GET /v1/users/me} 200 응답.
 *
 * <p>필드가 정확히 3개인 것이 계약이다 — 화면이 실제로 쓰는 값만 담는다. 프로필 항목(생년월일·성별·국가·표시 언어)은 스키마에만 있고 이 계약에는 없다.
 *
 * <p>{@code nicknameCode}는 저장된 숫자를 6자리로 0 채운 문자열이다(예: {@code 000123}) — 표시용 {@code #} 접두는 화면이 붙인다.
 */
public record UserProfileResponse(String nickname, String nicknameCode, String email) {

  /**
   * 0 채움을 응답 타입에 붙여 둔다 — 컨트롤러가 저장값을 제 나름대로 문자열로 만들면 한 곳이 빠졌을 때 같은 사용자의 코드가 화면마다 달라지고, 그 어긋남은 예외를 내지
   * 않는다.
   *
   * <p>결과 record를 통째로 받지 않는 것은 레이어 규칙 때문이다 — {@code dto.api}는 {@code dto.interdomain}을 참조하지
   * 않는다({@code yris-docs/context/backend/backend-module.md}).
   */
  public static UserProfileResponse from(String nickname, Long nicknameCode, String email) {
    return new UserProfileResponse(nickname, NicknameCodes.format(nicknameCode), email);
  }
}
