package com.yris.admin.blocklayout.dto.interdomain.query;

/**
 * 어드민 회차 목록 조회 입력 — <strong>받은 문자열 그대로</strong>다.
 *
 * <p>정수로 파싱해 담지 않는다 — 「정수가 아니다」를 프레임워크가 먼저 4xx로 처리하면 그 응답이 오류 카탈로그의 슬러그를 잃고, 화면은 슬러그로 문구를 고르므로 사유
 * 표시가 사라진다.
 *
 * @param page 페이지 번호. {@code null}이면 첫 페이지다
 * @param size 페이지 크기. {@code null}이면 기본값이다
 * @param season 시즌 필터. {@code null}이면 전 시즌이다
 * @param startAbsolute 이동할 통산 회차 번호. 주어지면 {@code page}는 무시된다
 */
public record AdminEpisodeListQuery(
    String page, String size, String season, String startAbsolute) {}
