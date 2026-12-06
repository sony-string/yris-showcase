package com.yris.core.trending.dto.interdomain.command;

import java.util.UUID;

/**
 * 가이드 조회 한 번을 집계에 남긴다 — 회원 번호와 방문자 번호 중 정확히 하나를 채운다.
 *
 * @param animeId 조회한 작품
 * @param userId 회원이면 계정 번호, 아니면 {@code null}
 * @param visitorId 비회원이면 쿠키·헤더로 돌아온 방문자 번호, 아니면 {@code null}. 이번 요청에서 새로 만든 번호는 세지 않으므로 오지 않는다
 */
public record GuideViewTallyCommand(long animeId, Long userId, UUID visitorId) {

  public GuideViewTallyCommand {
    if ((userId == null) == (visitorId == null)) {
      throw new IllegalArgumentException("회원 번호와 방문자 번호 중 정확히 하나만 있어야 합니다.");
    }
  }

  /** 집계 표의 보는 사람 키 — {@code u:<회원 번호>} | {@code v:<방문자 번호>}. */
  public String viewerKey() {
    return userId != null ? "u:" + userId : "v:" + visitorId;
  }
}
