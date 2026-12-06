package com.yris.admin.enrichment.dto.api.external.request;

/**
 * 판정 적재 본문.
 *
 * <p><strong>칸이 둘뿐인 것이 계약이다.</strong> 교정값·수리 지침 칸을 두지 않는다 — 계약이 이 두 유형에 그것을 금지하므로, 받을 칸을 만들면 거부될 값을
 * 받는 통로가 된다. 행위자 칸도 두지 않는다 — 본문으로 받으면 누구든 남의 이름으로 계약의 감사 열을 채운다.
 *
 * <p>본문에 모르는 키가 실려 와도 이 record에 자리가 없어 그대로 버려진다.
 *
 * @param decision {@code promote} 또는 {@code reject}. 어휘 검사는 service가 한다
 * @param reason 감사 사유. 반려만 관문이고 승격은 선택이다
 */
public record EnrichmentDecisionRequest(String decision, String reason) {}
