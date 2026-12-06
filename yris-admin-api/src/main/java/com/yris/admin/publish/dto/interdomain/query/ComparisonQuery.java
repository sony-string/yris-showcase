package com.yris.admin.publish.dto.interdomain.query;

/**
 * 판 비교의 대상 — 뷰 하나를 네 값으로 지목한다.
 *
 * <p>블록 종류가 필수인 것은 이 조회가 뷰 <strong>하나</strong>의 본문 둘을 내기 때문이다. 생략을 허용하면 한 경계의 블록 열 종 × 본문 둘이 한 응답에
 * 들어와 수 MB가 된다.
 *
 * @param animeId 대상 작품
 * @param boundary 경계 회차. {@code null}이면 적재된 최대 회차를 쓴다
 * @param lang 뷰 언어. {@code null}이면 {@code ko}다
 * @param blockType 블록 종류 — 필수다
 */
public record ComparisonQuery(long animeId, String boundary, String lang, String blockType) {}
