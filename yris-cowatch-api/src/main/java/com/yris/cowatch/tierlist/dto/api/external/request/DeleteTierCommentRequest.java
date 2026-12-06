package com.yris.cowatch.tierlist.dto.api.external.request;

/**
 * 댓글 삭제.
 *
 * @param password 비회원 댓글 비밀번호 — 회원 댓글이면 무시한다
 */
public record DeleteTierCommentRequest(String password) {

  /** 비밀번호를 가린다. */
  @Override
  public String toString() {
    return "DeleteTierCommentRequest[password=%s]".formatted(password == null ? null : "***");
  }
}
