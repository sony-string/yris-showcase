package com.yris.core.guiderequest.dto.interdomain.command;

import java.util.UUID;

/**
 * 가이드 요청 넣기·취소 — 회원 번호와 방문자 번호 중 정확히 하나를 채운다.
 *
 * @param userId 회원이면 계정 번호, 아니면 {@code null}
 * @param visitorId 비회원이면 소문자로 정규화된 방문자 번호, 아니면 {@code null}
 * @param animeId 경로로 받은 작품 번호
 */
public record GuideRequestCommand(Long userId, UUID visitorId, long animeId) {

  /** 표의 요청자 제약과 같은 규칙을 경계에서 먼저 지킨다 — 어기면 DB 까지 가서 제약 위반 500 이 된다. */
  public GuideRequestCommand {
    if ((userId == null) == (visitorId == null)) {
      throw new IllegalArgumentException("회원 번호와 방문자 번호 중 정확히 하나만 있어야 합니다.");
    }
  }
}
