package com.yris.admin.review.dto.interdomain.command;

import java.util.List;

/**
 * 상태 전이 — 승인·일괄 승인·검역 해제·승인 취소.
 *
 * <p>대상 키와 목표 상태를 원문으로 받는다. 형식 판정을 프레임워크에 넘기면 카탈로그 슬러그가 응답에 나오지 않는다.
 *
 * @param viewKeys 대상 뷰의 콜론 4튜플 목록 — 검증 전 원문이다
 * @param targetStatus 목표 상태 — 검증 전 원문이다
 * @param reason 자유 서식 사유(선택)
 * @param actorName 판정자 — 세션에서 온다
 */
public record PromoteViewsCommand(
    List<String> viewKeys, String targetStatus, String reason, String actorName) {}
