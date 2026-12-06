package com.yris.core.animelike.dto.interdomain.query;

import java.util.UUID;

/**
 * 좋아요를 눌렀는가 — 회원 번호와 방문자 번호 중 정확히 하나를 채운다({@code AnimeLikeCommand}와 같은 규칙).
 *
 * @param userId 회원이면 계정 번호, 아니면 {@code null}
 * @param visitorId 비회원이면 방문자 번호, 아니면 {@code null}
 * @param animeId 경로로 받은 작품 번호
 */
public record AnimeLikeQuery(Long userId, UUID visitorId, long animeId) {

  public AnimeLikeQuery {
    if ((userId == null) == (visitorId == null)) {
      throw new IllegalArgumentException("회원 번호와 방문자 번호 중 정확히 하나만 있어야 합니다.");
    }
  }
}
