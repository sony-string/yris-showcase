package com.yris.admin.anime.dto.api.external.response;

/**
 * 제목 불러오기 응답 — 공급자별 독립 블록. 안 보낸 식별자의 블록은 {@code null}이다.
 *
 * <p>{@code status}는 {@code "ok"} 아니면 {@code "failed"}다. 값이 없으면 {@code "ok"} + {@code null}이다.
 */
public record ExternalAnimeTitlesResponse(AnilistTitle anilist, TmdbTitle tmdb) {

  /** AniList 영어 제목. */
  public record AnilistTitle(String status, String titleEn) {}

  /** TMDB 한국어 이름. 미번역(영어 이름과 같음)이면 {@code titleKo}가 {@code null}이다. */
  public record TmdbTitle(String status, String titleKo) {}
}
