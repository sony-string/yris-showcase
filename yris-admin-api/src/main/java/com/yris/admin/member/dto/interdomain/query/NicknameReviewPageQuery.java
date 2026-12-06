package com.yris.admin.member.dto.interdomain.query;

/**
 * 닉네임 검토 목록 요청 — 쿼리 파라미터를 <strong>받은 그대로</strong> 문자열로 나른다. 기본값·범위 판정은 service 가 한다.
 *
 * <p>정수·열거로 받으면 형식 위반을 프레임워크가 먼저 4xx 로 끊어 카탈로그 슬러그({@code invalid-query})를 잃는다({@code
 * InquiryController} 선례).
 *
 * @param status {@code UNREVIEWED}·{@code REVIEWED}·{@code ALL}. 없거나 비면 {@code UNREVIEWED}
 * @param page 1부터 세는 페이지. 없으면 1
 * @param size 한 페이지 크기 — 1~100, 없으면 20(회원 목록과 같다)
 */
public record NicknameReviewPageQuery(String status, String page, String size) {}
