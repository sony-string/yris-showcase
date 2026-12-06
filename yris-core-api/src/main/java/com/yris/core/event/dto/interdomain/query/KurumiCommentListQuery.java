package com.yris.core.event.dto.interdomain.query;

/**
 * 댓글 목록 입력 — 최신순 커서 페이징.
 *
 * @param cursor 앞 쪽의 마지막 댓글 번호. 첫 쪽이면 null
 * @param limit 한 쪽의 최대 개수(1~50)
 * @param viewerUserId 보는 회원의 내부 계정 번호 — {@code mine} 판정용. 비회원이면 null
 */
public record KurumiCommentListQuery(Long cursor, int limit, Long viewerUserId) {}
