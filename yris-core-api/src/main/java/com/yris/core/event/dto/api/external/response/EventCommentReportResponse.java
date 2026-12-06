package com.yris.core.event.dto.api.external.response;

/**
 * 이벤트 댓글 신고 200 응답.
 *
 * @param hidden 신고 뒤 그 댓글이 가려졌는가 — 같은 사람이 다시 신고하면 아무것도 바뀌지 않고 지금 값을 준다
 */
public record EventCommentReportResponse(boolean hidden) {}
