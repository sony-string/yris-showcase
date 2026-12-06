package com.yris.core.event.dto.interdomain.command;

import java.util.UUID;

/**
 * 댓글 신고 입력 — 신고자는 회원이면 계정 번호, 비회원이면 방문자 번호 하나다.
 *
 * @param commentId 신고할 댓글
 * @param userId 회원 내부 계정 번호. 비회원이면 null
 * @param visitorId 비회원 방문자 번호. 회원이면 null
 */
public record ReportKurumiCommentCommand(long commentId, Long userId, UUID visitorId) {

  public static ReportKurumiCommentCommand byMember(long commentId, long userId) {
    return new ReportKurumiCommentCommand(commentId, userId, null);
  }

  public static ReportKurumiCommentCommand byGuest(long commentId, UUID visitorId) {
    return new ReportKurumiCommentCommand(commentId, null, visitorId);
  }
}
