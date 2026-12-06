package com.yris.core.event.dto.interdomain.command;

/**
 * 댓글 지우기 입력 — 회원만 지운다.
 *
 * @param commentId 지울 댓글
 * @param userId 지우는 회원의 내부 계정 번호
 */
public record DeleteKurumiCommentCommand(long commentId, long userId) {}
