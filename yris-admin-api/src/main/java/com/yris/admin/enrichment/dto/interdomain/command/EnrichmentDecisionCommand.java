package com.yris.admin.enrichment.dto.interdomain.command;

import java.util.UUID;

/**
 * 후보 하나에 판정을 적재하라는 요청.
 *
 * <p>교정값·수리 지침 칸이 없다 — 계약이 이 두 유형에 그것을 금지하므로 칸을 만들면 거부될 값을 받는 통로가 된다.
 *
 * @param animeId 경로의 작품 — 후보 실존 판정이 이 축으로 좁힌다
 * @param candidateId 지목한 후보
 * @param decision 판정값 원문. 어휘 검사는 service가 한다
 * @param reason 감사 사유 원문. 반려만 관문이다
 * @param actorName 판정자 — 인증된 세션에서만 온다. 요청 본문에는 이 칸이 없다
 */
public record EnrichmentDecisionCommand(
    long animeId, UUID candidateId, String decision, String reason, String actorName) {}
