package com.yris.admin.overview.dto.api.external.response;

import java.time.Instant;

/**
 * 잡 취소 요청의 접수 스탬프.
 *
 * <p>«멈췄다»가 아니라 «접수됐다»를 말한다. 실제 중단은 러너가 단위 경계에서 하고, 그 전이는 다음 폴링의 잡 상태로 드러난다.
 *
 * <p>재요청에도 <strong>최초</strong> 스탬프가 실린다 — 계약이 그렇게 멱등이다.
 *
 * @param cancelRequestedAt 접수 시각
 * @param cancelRequestedBy 요청자 어드민 이름
 */
public record JobCancelResponse(Instant cancelRequestedAt, String cancelRequestedBy) {}
