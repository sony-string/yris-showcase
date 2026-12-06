package com.yris.admin.inquiry.dto.interdomain.query;

/**
 * 문의 목록 조회 입력 — 쿼리 파라미터를 <strong>받은 문자열 그대로</strong> 든다.
 *
 * <p>정수·UUID 로 파싱해 담지 않는다. 타입 변환에 맡기면 «형식이 틀리다»를 프레임워크가 4xx 로 처리하고, 그 응답이 카탈로그 슬러그({@code
 * invalid-query})를 잃는다 — 화면은 슬러그로 문구를 고른다(형제 목록들과 같은 방식).
 *
 * @param category 카테고리 slug. {@code null}이면 걸지 않는다
 * @param status 처리 상태. {@code null}이면 걸지 않는다
 * @param submitterUid 제출자 계정의 대외 식별자. {@code null}이면 걸지 않는다
 */
public record InquiryPageQuery(
    String category, String status, String submitterUid, String page, String size) {}
