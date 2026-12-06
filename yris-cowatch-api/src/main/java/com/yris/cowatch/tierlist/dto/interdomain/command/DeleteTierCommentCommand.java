package com.yris.cowatch.tierlist.dto.interdomain.command;

import java.util.UUID;

/**
 * 댓글 삭제.
 *
 * @param commentId 댓글
 * @param memberId 요청 회원 — 토큰이 없으면 null
 * @param clientIp 호출자 IP — 비회원 댓글 삭제 시도 한도에 쓴다
 * @param password 비회원 댓글 비밀번호 — 없으면 null
 */
public record DeleteTierCommentCommand(
    long commentId, UUID memberId, String clientIp, String password) {

  /** 비밀번호를 가린다. */
  @Override
  public String toString() {
    return "DeleteTierCommentCommand[commentId=%d, member=%s, password=%s]"
        .formatted(commentId, memberId != null, password == null ? null : "***");
  }
}
