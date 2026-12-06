package com.yris.cowatch.common.room;

/**
 * 회차 참조 — 같이보기 회차 ID와 표시·순서용 TMDB 번호.
 *
 * @param cowatchEpisodeId 같이보기 회차 ID
 * @param season TMDB 시즌 번호. 방이 가리키는 작품이 지원 목록에서 빠졌을 때만 null
 * @param episode TMDB 시즌 안 화 번호. 방이 가리키는 작품이 지원 목록에서 빠졌을 때만 null
 */
public record EpisodeRef(long cowatchEpisodeId, Integer season, Integer episode) {}
