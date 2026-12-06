package com.yris.admin.review.dto.api.external.request;

/**
 * 대표 판 지정 요청 본문.
 *
 * <p>판 번호를 래퍼 타입으로 받는다 — 누락을 프레임워크가 0으로 접으면 «판 0을 골랐다»는 거짓 요청이 되고, 그 판정은 service가 카탈로그 슬러그로 내야 한다.
 *
 * @param version 검수·승인 대상으로 세울 판 번호. 검증 전 원문이다
 */
public record ActiveVersionRequest(Integer version) {}
