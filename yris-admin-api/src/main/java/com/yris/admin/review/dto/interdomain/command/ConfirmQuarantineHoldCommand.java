package com.yris.admin.review.dto.interdomain.command;

/**
 * 검역 유지 확인 — 상태는 그대로 두고 확인자·시각 스탬프만 남긴다.
 *
 * <p>사유가 없다. 계약 함수가 사유를 받지 않는다.
 *
 * @param viewKey 대상 뷰의 콜론 4튜플 — 검증 전 원문이다
 * @param actorName 확인자 — 세션에서 온다
 */
public record ConfirmQuarantineHoldCommand(String viewKey, String actorName) {}
