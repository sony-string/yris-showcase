package com.yris.cowatch.tierlist.dto.interdomain.command;

import java.util.UUID;

/**
 * 티어표 비공개·잠금 바꾸기.
 *
 * @param boardId 티어표
 * @param memberId 요청 회원 — 비회원이면 null
 * @param visitorId 요청 방문자 번호 — 없으면 null
 * @param isPrivate 새 비공개 값 — 그대로 두면 null
 * @param isLocked 새 잠금 값 — 그대로 두면 null
 */
public record UpdateTierBoardSettingsCommand(
    String boardId, UUID memberId, UUID visitorId, Boolean isPrivate, Boolean isLocked) {}
