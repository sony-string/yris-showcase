package com.yris.cowatch.tierlist.dto.interdomain.command;

import java.util.UUID;

/**
 * 티어표 제목 바꾸기.
 *
 * @param boardId 티어표
 * @param memberId 요청 회원 — 비회원이면 null
 * @param visitorId 요청 방문자 번호 — 없으면 null
 * @param title 요청 제목(검증 전)
 */
public record UpdateTierBoardTitleCommand(
    String boardId, UUID memberId, UUID visitorId, String title) {}
