package com.yris.core.guiderequest.dto.interdomain.query;

import java.util.UUID;

/**
 * 요청자 한 명의 요청 목록 — 회원 번호와 방문자 번호 중 정확히 하나를 채운다.
 *
 * @param userId 회원이면 계정 번호, 아니면 {@code null}
 * @param visitorId 비회원이면 방문자 번호, 아니면 {@code null}
 */
public record GuideRequestListQuery(Long userId, UUID visitorId) {

  public GuideRequestListQuery {
    if ((userId == null) == (visitorId == null)) {
      throw new IllegalArgumentException("회원 번호와 방문자 번호 중 정확히 하나만 있어야 합니다.");
    }
  }
}
