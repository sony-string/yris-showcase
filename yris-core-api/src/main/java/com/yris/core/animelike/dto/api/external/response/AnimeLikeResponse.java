package com.yris.core.animelike.dto.api.external.response;

/** 좋아요를 눌렀는가. 좋아요 수는 싣지 않는다(FR-8). */
public record AnimeLikeResponse(boolean liked) {}
