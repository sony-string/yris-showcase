package com.yris.core.event.dto.interdomain.command;

import java.util.UUID;

/**
 * 이벤트 댓글 신고 입력 — 신고자는 회원이면 계정 번호, 비회원이면 방문자 번호 하나다.
 *
 * @param eventKey 이벤트 키 — 다른 이벤트의 댓글은 없는 댓글이다
 * @param commentId 신고할 댓글
 * @param userId 회원 내부 계정 번호. 비회원이면 null
 * @param visitorId 비회원 방문자 번호. 회원이면 null
 */
public record ReportEventCommentCommand(
    String eventKey, long commentId, Long userId, UUID visitorId) {

  public static ReportEventCommentCommand byMember(String eventKey, long commentId, long userId) {
    return new ReportEventCommentCommand(eventKey, commentId, userId, null);
  }

  public static ReportEventCommentCommand byGuest(String eventKey, long commentId, UUID visitorId) {
    return new ReportEventCommentCommand(eventKey, commentId, null, visitorId);
  }
}
