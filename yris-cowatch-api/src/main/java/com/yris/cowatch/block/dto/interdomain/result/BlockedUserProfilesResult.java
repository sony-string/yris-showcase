package com.yris.cowatch.block.dto.interdomain.result;

import java.util.List;
import java.util.UUID;

/**
 * 닉네임을 붙인 차단 목록.
 *
 * @param profiles 차단한 사람 전부 — 나중에 차단한 사람이 앞
 */
public record BlockedUserProfilesResult(List<Profile> profiles) {

  public BlockedUserProfilesResult {
    profiles = List.copyOf(profiles);
  }

  /**
   * 차단한 사람 한 명.
   *
   * @param userId 차단한 UID
   * @param nickname 닉네임 — 풀지 못하면 null
   * @param nicknameCode {@code #} 없는 숫자 6자리 — 풀지 못하면 null
   */
  public record Profile(UUID userId, String nickname, String nicknameCode) {}
}
