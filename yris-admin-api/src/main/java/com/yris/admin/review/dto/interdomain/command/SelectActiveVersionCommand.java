package com.yris.admin.review.dto.interdomain.command;

/**
 * 대표 판 지정 — 활성 포인터만 옮기고 어느 판의 상태도 바꾸지 않는다.
 *
 * @param viewKey 대상 뷰의 콜론 4튜플 — 검증 전 원문이다
 * @param version 세울 판 번호 — 검증 전 원문이라 {@code null}일 수 있다
 * @param actorName 판을 고른 사람 — 세션에서 온다
 */
public record SelectActiveVersionCommand(String viewKey, Integer version, String actorName) {}
