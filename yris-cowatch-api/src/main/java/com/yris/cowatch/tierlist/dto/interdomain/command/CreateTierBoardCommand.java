package com.yris.cowatch.tierlist.dto.interdomain.command;

import java.util.UUID;

/**
 * 티어표 만들기.
 *
 * @param visitorId 만든 브라우저의 방문자 번호
 * @param memberId 주인 계정 — 비회원이면 null
 * @param clientIp 호출자 IP — 레이트리밋에 쓴다
 * @param title 요청 제목(검증 전)
 */
public record CreateTierBoardCommand(
    UUID visitorId, UUID memberId, String clientIp, String title) {}
