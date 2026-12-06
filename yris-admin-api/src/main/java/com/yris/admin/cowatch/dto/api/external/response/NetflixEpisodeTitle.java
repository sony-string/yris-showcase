package com.yris.admin.cowatch.dto.api.external.response;

/** 넷플릭스 회차 제목 한 줄 — 대조용, 저장하지 않는다(LD-3). */
public record NetflixEpisodeTitle(long netflixVideoId, String title) {}
