package com.yris.admin.inquiry.dto.api.external.request;

/**
 * 상태 전환 요청.
 *
 * <p>검증을 애노테이션에 맡기지 않는다 — 프레임워크가 만든 400 은 카탈로그 슬러그를 달지 못하고, 화면은 슬러그로 문구를 고른다(형제 엔드포인트와 같은 방식).
 *
 * @param status 요청 상태 — 어휘 판정은 service 가 한다
 * @param note 종결 메모(선택). 종결이 아닌 전환에 실리면 거절이다
 */
public record InquiryStatusChangeRequest(String status, String note) {}
