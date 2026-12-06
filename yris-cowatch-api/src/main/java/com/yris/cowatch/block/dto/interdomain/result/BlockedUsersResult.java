package com.yris.cowatch.block.dto.interdomain.result;

import java.util.List;
import java.util.UUID;

/**
 * 차단 목록.
 *
 * @param userIds 차단한 UID 전부 — 순서 무보장
 */
public record BlockedUsersResult(List<UUID> userIds) {

  public BlockedUsersResult {
    userIds = List.copyOf(userIds);
  }
}
