package com.yris.cowatch.tierlist.dto.interdomain.command;

import java.util.UUID;

/**
 * 좋아요 켜기·끄기.
 *
 * @param boardId 티어표
 * @param visitorId 방문자 번호
 * @param liked 켜면 true
 */
public record ToggleTierLikeCommand(String boardId, UUID visitorId, boolean liked) {}
