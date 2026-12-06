package com.yris.admin.anime.dto.interdomain.query;

/**
 * 작품 관리 목록 한 묶음 요청 — 파라미터를 <strong>받은 문자열 그대로</strong> 나른다.
 *
 * <p>숫자 변환·범위 검증은 service가 한다. 프레임워크 바인딩에 맡기면 위반이 {@code invalid-request}로 덮여 계약이 정한 {@code
 * invalid-query}가 나오지 않는다(ARCH-FDH-135 §5).
 *
 * @param cursor 직전 묶음의 마지막 작품 식별자. 없으면 {@code null}
 * @param size 한 묶음 크기. 없으면 {@code null}
 * @param query 검색어. 없으면 {@code null}
 */
public record AnimeManageListQuery(String cursor, String size, String query) {}
