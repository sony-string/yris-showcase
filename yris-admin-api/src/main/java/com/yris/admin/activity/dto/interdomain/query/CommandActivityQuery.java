package com.yris.admin.activity.dto.interdomain.query;

/**
 * 명령 기록 조회 입력 — 쿼리 파라미터를 <strong>받은 문자열 그대로</strong> 든다.
 *
 * <p>정수·시각으로 파싱해 담지 않는다. 애노테이션 검증이나 타입 변환에 맡기면 «형식이 틀리다»를 프레임워크가 4xx로 처리하고, 응답의 {@code detail}이
 * 카탈로그의 사유 문면을 잃는다 — 화면은 슬러그로 문구를 고르고 사람은 {@code detail}로 요청을 고친다.
 *
 * @param animeId 대상 작품 — 경로가 정수로 이미 받았다
 * @param group 명령 갈래 슬러그. {@code null}이면 걸지 않는다
 * @param actor 적재자 이름 검색어. {@code null}이면 걸지 않는다
 * @param from 적재 시각 하한(ISO-8601). {@code null}이면 없다
 * @param to 적재 시각 상한(ISO-8601). {@code null}이면 없다
 * @param page 페이지 번호. {@code null}이면 첫 페이지다
 * @param size 페이지 크기. {@code null}이면 기본값이다
 */
public record CommandActivityQuery(
    long animeId, String group, String actor, String from, String to, String page, String size) {}
