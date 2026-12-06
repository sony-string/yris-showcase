package com.yris.cowatch.tierlist.dto.api.external.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * 댓글·답글 쓰기. 글자 수(코드 포인트)는 서비스가 본다.
 *
 * @param parentId 답글이면 최상위 댓글
 * @param body 본문
 * @param guestName 비회원 이름 — 회원이면 무시한다
 * @param password 비회원 비밀번호 — 회원이면 무시한다
 */
public record CreateTierCommentRequest(
    @Positive Long parentId, @NotNull String body, String guestName, String password) {

  /** 비밀번호를 가린다 — 요청이 로그·예외 메시지에 실려도 나가지 않게. */
  @Override
  public String toString() {
    return "CreateTierCommentRequest[parentId=%s, password=%s]"
        .formatted(parentId, password == null ? null : "***");
  }
}
