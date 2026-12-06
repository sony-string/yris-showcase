package com.yris.core.users.dto.api.internal.response;

import com.yris.core.users.nickname.NicknameCodes;
import java.util.List;
import java.util.UUID;

/**
 * {@code GET /v1/internal/users/profiles} 200 응답 — 같이보기 서버가 방장 이름을 그리는 데 쓴다.
 *
 * <p>항목 필드가 정확히 3개인 것이 계약이다. 프로필 항목이나 이메일이 붙으면 서비스 간 경로로 개인정보가 새 나간다. 없거나 탈퇴한 사용자는 항목에서 빠지고, 항목 순서는
 * 보장하지 않는다.
 *
 * @param items 찾은 사용자. 하나도 없으면 빈 배열
 */
public record UserProfilesInternalResponse(List<Item> items) {

  /**
   * 사용자 한 명의 표시 이름.
   *
   * @param userId 사용자 대외 식별자
   * @param nickname 닉네임
   * @param nicknameCode 저장된 숫자를 6자리로 0 채운 문자열(예: {@code 000123}) — 표시용 {@code #}는 화면이 붙인다
   */
  public record Item(UUID userId, String nickname, String nicknameCode) {

    /**
     * 0 채움을 응답 타입에 붙여 둔다 — 표시 조회 응답과 같은 변환 하나를 거쳐야 같은 사용자의 코드가 화면마다 달라지지 않는다.
     *
     * <p>결과 record를 통째로 받지 않는 것은 레이어 규칙 때문이다 — 웹 경계 DTO는 도메인 간 계약 record를 참조하지 않는다.
     */
    public static Item from(UUID userId, String nickname, Long nicknameCode) {
      return new Item(userId, nickname, NicknameCodes.format(nicknameCode));
    }
  }
}
