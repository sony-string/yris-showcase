package com.yris.admin.publish.dto.interdomain.result;

/**
 * 목록 강조 변경의 결과 — 저장된 값 하나.
 *
 * @param listBadge {@code new}·{@code update}, 강조가 꺼졌으면 {@code null}. 같은 값으로 다시 불러도 같은 값이 나온다(멱등)
 */
public record ListBadgeResult(String listBadge) {}
