package com.yris.cowatch.common.room;

import com.yris.cowatch.common.catalog.AnimeTitle;

/**
 * 방의 짧은 정보({@link RoomBriefs}).
 *
 * @param title 방제
 * @param animeTitle 작품명. 요약에 작품이 없으면 null
 * @param nowEpisode 지금 회차. 요약에 없으면 null
 * @param visibility 방 종류. 요약에 없으면 null
 */
public record RoomBrief(
    String title, AnimeTitle animeTitle, EpisodeRef nowEpisode, RoomVisibility visibility) {}
