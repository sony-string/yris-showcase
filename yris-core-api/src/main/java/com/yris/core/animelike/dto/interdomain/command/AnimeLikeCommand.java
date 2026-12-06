package com.yris.core.animelike.dto.interdomain.command;

import java.util.UUID;

/**
 * 좋아요 넣기·취소 — 회원 번호와 방문자 번호 중 정확히 하나를 채운다.
 *
 * @param userId 회원이면 계정 번호, 아니면 {@code null}
 * @param visitorId 비회원이면 방문자 번호 필터가 정한 번호, 아니면 {@code null}
 * @param animeId 경로로 받은 작품 번호
 */
public record AnimeLikeCommand(Long userId, UUID visitorId, long animeId) {

  /** 표의 누른 사람 제약과 같은 규칙을 경계에서 먼저 지킨다. */
  public AnimeLikeCommand {
    if ((userId == null) == (visitorId == null)) {
      throw new IllegalArgumentException("회원 번호와 방문자 번호 중 정확히 하나만 있어야 합니다.");
    }
  }
}
