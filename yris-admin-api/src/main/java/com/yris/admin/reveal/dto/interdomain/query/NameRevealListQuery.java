package com.yris.admin.reveal.dto.interdomain.query;

/**
 * 공개 회차 목록 조회 조건 — <strong>검증 전 문자열 그대로</strong> 받는다. 형식 위반을 프레임워크가 먼저 거르면 응답이 오류 카탈로그의 슬러그를 잃는다.
 *
 * @param animeId 대상 작품
 * @param kind 종류 칸. {@code null}이면 인물이다
 * @param q 검색어. {@code null}이면 걸지 않는다
 * @param page 1부터 세는 쪽 번호. {@code null}이면 첫 쪽이다
 */
public record NameRevealListQuery(long animeId, String kind, String q, String page) {}
