package com.yris.admin.publish.dto.interdomain.result;

/**
 * 공개 축 한 벌 — 작품 상태와 «숨기면 사라질 게시본» 건수.
 *
 * <p>건수의 모수가 <strong>경계가 아니라 작품 전체</strong>다(ARCH-FDH-146 §4.1 · US-4.1). 어드민이 확인 대화에서 읽는 값은 «지금 보고
 * 있는 회차에서 몇 건»이 아니라 «이 작품에서 몇 건»이고, 경계로 좁히면 그 수치가 실제 영향 범위보다 작아 보인다.
 *
 * @param status 작품 축의 노출 상태
 * @param publishedViewCount 그 작품 전체의 게시 중 뷰 수 — 실제로 지워지는 것은 아니다(US-4.2)
 * @param listBadge 목록 강조 — {@code new}·{@code update}, 강조가 없으면 {@code null}
 */
public record VisibilityResult(String status, long publishedViewCount, String listBadge) {}
