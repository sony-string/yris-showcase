package com.yris.admin.enrichment.dto.interdomain.command;

import java.util.UUID;

/**
 * 그 후보에 걸린 판정을 회수하라는 요청.
 *
 * <p>지목 축이 명령이 아니라 <strong>후보</strong>다. 카드가 명령 번호를 모르는 채로 취소를 걸 수 있어야 하고, 그래서 응답이 명령 번호를 싣지 않는다.
 *
 * @param animeId 경로의 작품 — 판정 명령 조회가 이 축으로 좁힌다
 * @param candidateId 지목한 후보
 * @param reason 취소 사유 원문. 선택 입력이다
 * @param actorName 취소자 — 인증된 세션에서만 온다
 */
public record CancelEnrichmentDecisionCommand(
    long animeId, UUID candidateId, String reason, String actorName) {}
