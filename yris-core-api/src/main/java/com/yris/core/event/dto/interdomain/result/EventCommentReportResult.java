package com.yris.core.event.dto.interdomain.result;

/**
 * 이벤트 댓글 신고 결과.
 *
 * @param hidden 신고 뒤 그 댓글이 가려졌는가
 */
public record EventCommentReportResult(boolean hidden) {}
