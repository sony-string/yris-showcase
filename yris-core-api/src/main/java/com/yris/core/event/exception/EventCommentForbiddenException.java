package com.yris.core.event.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;

/**
 * 지울 수 없는 이벤트 댓글 — 403 {@code event-comment-forbidden}.
 *
 * <p>남의 회원 댓글과 비회원 댓글이 같은 응답이다. 비회원 댓글은 쓴 사람도 지우지 못한다(계정이 없어 쓴 사람을 가릴 수 없다). 404 로 가리지 않는 것은 댓글이
 * 누구에게나 보이는 공개 목록이라 존재를 숨길 까닭이 없어서다.
 */
public class EventCommentForbiddenException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public EventCommentForbiddenException() {
    super(ErrorCode.EVENT_COMMENT_FORBIDDEN, "자기 댓글만 지울 수 있습니다.");
  }
}
