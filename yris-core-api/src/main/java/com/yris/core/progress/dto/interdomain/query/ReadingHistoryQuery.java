package com.yris.core.progress.dto.interdomain.query;

/**
 * 이어보기 입력 겸 동기화 전 서버 상태 조회 — {@code GET /v1/users/me/reading-history} (FR-15).
 *
 * <p>페이지 파라미터가 없다: 전량 반환이다(§6 D-8 — 사용자당 작품 수 ≤ 수십인 데모 규모, 커서 검토 조건에도 미달).
 */
public record ReadingHistoryQuery(Long userId) {}
