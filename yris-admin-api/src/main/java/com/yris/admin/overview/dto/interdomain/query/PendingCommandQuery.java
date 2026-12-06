package com.yris.admin.overview.dto.interdomain.query;

/**
 * 미소화 명령 조회 조건.
 *
 * <p>대상 뷰 좁히기를 <strong>검증 전 문자열 그대로</strong> 받는다. 형식 위반을 프레임워크가 먼저 거르면 응답의 오류 종류가 카탈로그 밖 값으로 덮여,
 * 화면이 사유를 고를 수 없다.
 *
 * @param animeId 대상 작품
 * @param viewKey 좁힐 대상 뷰. {@code null}이면 그 작품의 미소화 명령 전량이다
 */
public record PendingCommandQuery(long animeId, String viewKey) {}
