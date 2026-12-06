package com.yris.core.event.dto.interdomain.command;

/**
 * 이벤트 댓글 지우기 입력 — 회원만 지운다.
 *
 * @param eventKey 이벤트 키 — 다른 이벤트의 댓글은 없는 댓글이다
 * @param commentId 지울 댓글
 * @param userId 지우는 회원의 내부 계정 번호
 */
public record DeleteEventCommentCommand(String eventKey, long commentId, long userId) {}
