package com.yris.cowatch.block.dto.api.external.response;

import java.util.List;
import java.util.UUID;

/**
 * 닉네임을 붙인 내 차단 목록 {@code GET /v1/blocked-users/profiles}의 본문.
 *
 * @param items 차단한 사람 전부 — 나중에 차단한 사람이 앞, 없으면 빈 배열. 차단 시각은 내보내지 않는다
 */
public record BlockedUserProfilesResponse(List<Item> items) {

  /**
   * 차단한 사람 한 명 — 방 목록의 {@code host}와 같은 모양이다.
   *
   * @param userId 차단한 UID
   * @param nickname 닉네임 — 풀지 못하면 null
   * @param nicknameCode {@code #} 없는 숫자 6자리 — 풀지 못하면 null
   */
  public record Item(UUID userId, String nickname, String nicknameCode) {}
}
