package com.yris.admin.guiderequest.dto.interdomain.query;

/**
 * 가이드 요청 목록 조회 입력 — 쿼리 파라미터를 받은 문자열 그대로 든다.
 *
 * <p>열거형으로 받지 않는다. 프레임워크가 변환에 실패하면 카탈로그 슬러그({@code invalid-query}) 없는 4xx가 나가고, 화면은 슬러그로 문구를 고른다 —
 * 검증은 서비스 몫이다(형제 목록들과 같은 방식).
 *
 * @param status {@code preparing}·{@code all}. {@code null}이면 {@code preparing}
 * @param sort {@code count}·{@code recent}. {@code null}이면 {@code count}
 */
public record GuideRequestListQuery(String status, String sort) {}
