package com.yris.cowatch.room.repository;

import com.yris.cowatch.common.catalog.AnimeTitle;

/**
 * 작품 집계 한 줄 — 열린 방 전체 기준.
 *
 * @param cowatchTitleId 같이보기 작품
 * @param animeId 이은 가이드 작품 ID. 잇지 않았거나 집계에 작품 값이 없으면 null
 * @param title 작품명. 집계에 작품 값이 없으면 null
 * @param roomCount 열린 방 수
 */
public record AnimeRoomCount(long cowatchTitleId, Long animeId, AnimeTitle title, long roomCount) {}
