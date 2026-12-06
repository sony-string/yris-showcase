package com.yris.admin.dashboard.dto.interdomain.query;

/**
 * 작품 목록 조회 입력 — <strong>받은 문자열 그대로</strong>다.
 *
 * <p>정수로 파싱해 담지 않는다. 애노테이션 검증이나 타입 변환에 맡기면 «정수가 아니다»를 프레임워크가 4xx로 처리하고, 응답의 {@code type}이 카탈로그 슬러그가
 * 아니라 일반 형식 오류로 덮인다 — 화면은 슬러그로 문구를 고르므로 그 순간 사유 표시가 사라진다.
 *
 * @param page 페이지 번호. {@code null}이면 지정하지 않은 것이고 서버가 첫 페이지로 본다
 * @param size 페이지 크기. {@code null}이면 지정하지 않은 것이고 서버가 기본값을 쓴다
 */
public record AnimeListQuery(String page, String size) {}
