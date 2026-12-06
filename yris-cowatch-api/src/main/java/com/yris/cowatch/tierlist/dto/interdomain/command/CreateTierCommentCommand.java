package com.yris.cowatch.tierlist.dto.interdomain.command;

import java.util.UUID;

/**
 * 댓글·답글 쓰기.
 *
 * @param boardId 티어표
 * @param memberId 회원 작성자 — 비회원이면 null
 * @param visitorId 방문자 번호 — 없으면 null
 * @param clientIp 호출자 IP
 * @param parentId 답글이면 최상위 댓글
 * @param body 본문(검증 전)
 * @param guestName 비회원 이름(검증 전) — 회원이면 무시
 * @param password 비회원 비밀번호(검증 전) — 회원이면 무시
 */
public record CreateTierCommentCommand(
    String boardId,
    UUID memberId,
    UUID visitorId,
    String clientIp,
    Long parentId,
    String body,
    String guestName,
    String password) {

  /** 비밀번호를 가린다. */
  @Override
  public String toString() {
    return "CreateTierCommentCommand[boardId=%s, member=%s, parentId=%s, password=%s]"
        .formatted(boardId, memberId != null, parentId, password == null ? null : "***");
  }
}
