package com.yris.admin.activity.dto.interdomain.query;

/**
 * 상태 전이 조회 요청 — 쿼리 파라미터 원문 그대로. 해석·검증은 service 몫이다(SPEC-FDH-144-transitions §3).
 *
 * @param group 전이 갈래 슬러그. {@code null}이면 걸지 않는다
 * @param actor 사람 이름 검색어. {@code null}이면 걸지 않는다
 * @param from 발생 시각 하한(ISO-8601). {@code null}이면 없다
 * @param to 발생 시각 상한(ISO-8601, 미포함). {@code null}이면 없다
 * @param page 페이지 번호 원문. {@code null}이면 첫 페이지
 * @param size 페이지 크기 원문. {@code null}이면 기본값
 */
public record TransitionActivityQuery(
    long animeId, String group, String actor, String from, String to, String page, String size) {}
