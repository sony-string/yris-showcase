package com.yris.cowatch.room.repository;

import com.yris.cowatch.common.catalog.AnimeTitle;

/**
 * 로비 작품 집계의 작품 값({@code cowatch:room:lobby:anime-title}의 값) — 이은 가이드 작품과 작품명.
 *
 * <p>요약의 {@code anime}에 담는 것과 같은 값이다. 로비 작품 후보가 {@code animeId}·{@code title}을 그대로 싣는다.
 *
 * @param animeId 이은 가이드 작품 ID, 없으면 null
 * @param title 작품명 — 늘 객체로 싣고 빈 언어는 null 그대로
 */
public record LobbyAnime(Long animeId, AnimeTitle title) {

  /** 요약의 작품 값에서 뽑는다. 작품명이 없으면 두 언어가 null인 객체로 둔다. */
  public static LobbyAnime of(RoomSummary.Anime anime) {
    AnimeTitle title = anime.title();
    return new LobbyAnime(anime.animeId(), title == null ? new AnimeTitle(null, null) : title);
  }
}
