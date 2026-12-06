package com.yris.cowatch.room.dto.interdomain.result;

import com.yris.cowatch.common.catalog.AnimeTitle;

/**
 * 작품 후보 한 줄 — 열린 방 전체 기준.
 *
 * @param cowatchTitleId 같이보기 작품
 * @param animeId 이은 가이드 작품 ID, 없으면 null
 * @param title 작품명 두 언어
 * @param roomCount 열린 방 수
 */
public record LobbyAnimeResult(
    long cowatchTitleId, Long animeId, AnimeTitle title, long roomCount) {}
