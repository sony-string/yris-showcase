package com.yris.admin.review.dto.interdomain.command;

import java.util.Map;

/**
 * 검수 명령 적재 — 블록 재생성·값 교정·재번역.
 *
 * <p>전부 검증 전 원문이다. 유형·사유·지침·교정값의 규칙은 service가 한 벌로 판정한다.
 *
 * @param commandType 명령 유형
 * @param viewKey 대상 뷰의 콜론 4튜플
 * @param reason 적재 사유 — 필수다
 * @param instruction 수리 지침(선택) — 재생성·재번역만
 * @param correction 값 교정 전용 교정값. 다른 유형에서는 {@code null}이어야 한다
 * @param actorName 적재자 — 세션에서 온다
 */
public record EnqueueReviewCommand(
    String commandType,
    String viewKey,
    String reason,
    String instruction,
    Map<String, Object> correction,
    String actorName) {}
