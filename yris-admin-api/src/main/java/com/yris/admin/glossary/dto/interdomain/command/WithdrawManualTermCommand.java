package com.yris.admin.glossary.dto.interdomain.command;

/**
 * 수기 사전 등재 철회 — 사전이 그 표면을 아예 다루지 않게 한다.
 *
 * <p>사유가 선택인 것이 등재 철회와 갈리는 지점이다. 이쪽은 사람이 스스로 올린 것을 스스로 내리는 일이라 「왜 물렸나」가 다음 판단의 재료가 되지 않는다.
 *
 * @param animeId 대상 작품
 * @param surfaceEn 물릴 등재의 원 표면 — 목록 행이 준 값을 그대로 되돌려받는다
 * @param reason 철회 사유. <strong>선택</strong>이며 감사 전용이다
 * @param actorName 철회자 — 인증 컨텍스트에서 온다
 */
public record WithdrawManualTermCommand(
    long animeId, String surfaceEn, String reason, String actorName) {}
