package com.yris.core.anime.dto.interdomain.query;

/**
 * 게시 작품 목록·검색 조회 계약.
 *
 * @param lang 표시 언어({@code en|ko}) — 웹 경계에서 검증된 값
 * @param q 검색어({@code null} = 목록 경로). 정규화·매칭 판정은 전부 DB 함수 몫이다
 * @param userId 인증된 사용자의 내부 id({@code null} = 익명). {@code recentView} 동봉 여부만 가른다 — 목록·검색 결과 자체는 인증과
 *     무관하다(SPEC-FDH-27-entry §2)
 */
public record AnimeListQuery(String lang, String q, Long userId) {}
