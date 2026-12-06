package com.yris.admin.review.dto.api.external.request;

import java.util.List;

/**
 * 상태 전이 요청 본문 — 승인·일괄 승인·검역 해제·승인 취소가 목표 상태 하나로 갈린다.
 *
 * <p>검증 애노테이션을 붙이지 않는다. 카탈로그 슬러그를 응답에 살리려면 선검증이 service 몫이어야 한다 — 프레임워크가 먼저 거절하면 {@code type}이
 * {@code invalid-request}로 덮여 «빈 목록»과 «형식이 틀린 키»가 같은 응답이 된다.
 *
 * @param viewKeys 대상 뷰의 콜론 4튜플 목록. 승인은 여럿, 검역 해제·승인 취소는 하나만 받는다
 * @param targetStatus 목표 상태 — {@code validated}(검역 해제)·{@code approved}(승인)·{@code draft}(승인 취소)
 * @param reason 자유 서식 사유(선택). 전이 이력에 감사용으로 남는다
 */
public record PromoteViewsRequest(List<String> viewKeys, String targetStatus, String reason) {}
