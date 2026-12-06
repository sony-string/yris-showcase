package com.yris.core.anime.dto.interdomain.query;

/**
 * 작품 하나가 공개 목록에 나오는지 묻는다.
 *
 * @param animeId 경로로 받은 작품 번호 — 없는 번호여도 된다
 */
public record PublishedAnimeQuery(long animeId) {}
