package com.yris.admin.cowatch.dto.api.external.response;

/** 회차 직접 추가 {@code {result, cowatchEpisodeId}} — 새 회차 ID를 더한 쓰기 응답(ARCH §5.1). */
public record EpisodeAddResponse(CowatchTitleResponse result, long cowatchEpisodeId) {}
