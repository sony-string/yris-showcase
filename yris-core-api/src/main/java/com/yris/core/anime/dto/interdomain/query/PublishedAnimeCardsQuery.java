package com.yris.core.anime.dto.interdomain.query;

/**
 * 공개 목록 카드의 표시 제목·커버만 묻는다.
 *
 * @param lang 표시 언어({@code en|ko}) — 웹 경계에서 검증된 값
 */
public record PublishedAnimeCardsQuery(String lang) {}
