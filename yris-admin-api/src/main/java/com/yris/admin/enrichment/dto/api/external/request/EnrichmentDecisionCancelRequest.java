package com.yris.admin.enrichment.dto.api.external.request;

/**
 * 판정 회수 본문 — <strong>전체가 선택</strong>이다.
 *
 * <p>사유가 관문이 아니므로 본문 없는 요청이 곧 「사유를 적지 않은 정상 회수」다. 본문을 필수로 두면 그 요청이 형식 위반으로 끝난다.
 *
 * @param reason 취소 사유. 비어도 회수를 막지 않고, 값이 있으면 감사 사유로 그대로 넘어간다
 */
public record EnrichmentDecisionCancelRequest(String reason) {}
