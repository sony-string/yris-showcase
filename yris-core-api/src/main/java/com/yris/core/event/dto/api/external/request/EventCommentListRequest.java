package com.yris.core.event.dto.api.external.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;

/**
 * 이벤트 댓글 목록 쿼리 파라미터.
 *
 * <p>빈 값({@code ?cursor=&limit=})은 없는 것으로 본다 — 첫 쪽을 부르는 화면이 빈 커서를 그대로 실어 보낼 수 있다.
 *
 * @param cursor 앞 쪽 응답의 {@code nextCursor} — 불투명 문자열이지만 지금은 댓글 번호(양의 정수)다. 없으면 첫 쪽
 * @param limit 한 쪽의 최대 개수 — 1~50, 없으면 20
 */
public record EventCommentListRequest(
    @Pattern(regexp = "[1-9][0-9]{0,17}", message = "cursor 형식이 올바르지 않다") String cursor,
    @Min(1) @Max(50) Integer limit) {

  public EventCommentListRequest {
    cursor = cursor == null || cursor.isBlank() ? null : cursor;
  }
}
