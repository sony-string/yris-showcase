package com.yris.admin.tierlist.dto.interdomain.command;

/**
 * 티어표 제목 직접 입력.
 *
 * @param boardId 티어표 공개 식별자({@code t_…})
 * @param actorName 세션에서 온 어드민
 */
public record RenameTierBoardCommand(String boardId, String title, String actorName) {}
