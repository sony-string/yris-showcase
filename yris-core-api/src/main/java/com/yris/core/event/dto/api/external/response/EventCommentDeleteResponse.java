package com.yris.core.event.dto.api.external.response;

/**
 * 이벤트 댓글 지우기 200 응답.
 *
 * @param id 지운 댓글 번호
 */
public record EventCommentDeleteResponse(long id) {}
