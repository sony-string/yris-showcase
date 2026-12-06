package com.yris.core.guide.dto.api.external.response;

/**
 * 페이저용 인접 회차 — 튜플 + 제목 (2026-07-30 Figma 정합 확장).
 *
 * <p>{@code title}은 그 회차의 번역 포인터를 요청 언어로 해소한 값이며 nullable이다 — null이면 FE가 번호만 표시한다. 회차 제목은 D-22 노출
 * 예외라 게이팅과 무관하다.
 */
public record EpisodeLinkResponse(int seasonNumber, int episodeNumber, String title) {}
