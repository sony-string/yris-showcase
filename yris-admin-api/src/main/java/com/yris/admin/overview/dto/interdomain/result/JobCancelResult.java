package com.yris.admin.overview.dto.interdomain.result;

import java.time.Instant;

/**
 * 잡 취소 요청의 접수 스탬프.
 *
 * <p>«멈췄다»가 아니라 «접수됐다»를 말하는 값이다. 잡을 실제로 멈추는 것은 러너이고, 그 전이는 다음 폴링의 잡 상태로 드러난다.
 *
 * <p>재요청에도 <strong>최초</strong> 스탬프가 실린다 — 계약이 그렇게 멱등이라, 같은 버튼을 두 번 눌러도 «누가 언제 처음 눌렀나»가 바뀌지 않는다.
 *
 * @param cancelRequestedAt 접수 시각
 * @param cancelRequestedBy 요청자 어드민 이름
 */
public record JobCancelResult(Instant cancelRequestedAt, String cancelRequestedBy) {}
