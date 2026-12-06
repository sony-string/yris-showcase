package com.yris.admin.review.dto.interdomain.query;

/**
 * 검수 목록 조회 조건 — <strong>검증 전 문자열 그대로</strong> 받는다.
 *
 * <p>형식 위반을 프레임워크가 먼저 거르면 응답의 오류 종류가 카탈로그 밖 값으로 덮여, 화면이 «언어를 안 보냈다»를 조회 파라미터 위반으로 고를 수 없다.
 *
 * @param animeId 대상 작품
 * @param boundary 경계 회차. {@code null}이면 최대 경계로 착지한다
 * @param lang 뷰 언어 — 필수다. 기본 착지 언어는 화면 몫이다
 * @param unreviewedOnly 검수 대상(draft·validated)만 남기는가. {@code null}이면 전 상태다
 */
public record ReviewQueueQuery(long animeId, String boundary, String lang, String unreviewedOnly) {}
