package com.yris.core.event.exception;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.common.exception.YrisException;
import java.io.Serial;

/**
 * 없는 이벤트 댓글 — 404 {@code event-comment-not-found}.
 *
 * <p>번호가 있어도 주소의 이벤트와 다른 이벤트의 댓글이면 이 응답이다. 지우기에서는 신고로 가린 댓글도 이 응답이다 — 가린 댓글은 목록에서 빠져 화면이 지우기를 부를 일이
 * 없고, 지울 수 있게 두면 신고된 글이 「본인 삭제」로 처리돼 가림의 흔적까지 사라진다.
 */
public class EventCommentNotFoundException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public EventCommentNotFoundException() {
    super(ErrorCode.EVENT_COMMENT_NOT_FOUND, "댓글을 찾을 수 없습니다.");
  }
}
