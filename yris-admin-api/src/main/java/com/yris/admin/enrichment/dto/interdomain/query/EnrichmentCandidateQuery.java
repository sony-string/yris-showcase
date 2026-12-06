package com.yris.admin.enrichment.dto.interdomain.query;

/**
 * 대기 후보 목록 조회의 <strong>원문 그대로</strong>인 조건.
 *
 * <p>쿼리 파라미터를 문자열로 나른다. 정수·열거로 선언하면 「형식이 틀리다」를 프레임워크가 먼저 4xx로 처리하고, 그 응답의 {@code detail}이 카탈로그의 사유
 * 문면을 잃는다 — 해석과 거절은 service의 검증기 몫이다.
 *
 * @param animeId 경로의 작품 식별자
 * @param episodeFrom 회차 구간 시작. 생략하면 열린 구간이다
 * @param episodeTo 회차 구간 끝. 생략하면 열린 구간이다
 * @param blockType 블록 종류. 생략하면 걸지 않는다
 * @param failedCondition 미통과 조건 슬러그 한 값. 생략하면 걸지 않는다
 * @param page 1부터 세는 쪽 번호. 생략하면 첫 쪽이다
 * @param size 쪽 크기. 생략하면 기본값이고 상한을 넘으면 상한으로 접힌다
 */
public record EnrichmentCandidateQuery(
    long animeId,
    String episodeFrom,
    String episodeTo,
    String blockType,
    String failedCondition,
    String page,
    String size) {}
