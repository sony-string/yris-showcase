package com.yris.admin.cowatch.dto.api.external.response;

/** 넷플릭스 쿼리 설정 {@code {videosQueryId, videosQueryVersion}}(§3.5). */
public record NetflixConfigResponse(String videosQueryId, int videosQueryVersion) {}
