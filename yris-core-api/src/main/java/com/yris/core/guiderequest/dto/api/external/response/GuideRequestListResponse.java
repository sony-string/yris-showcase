package com.yris.core.guiderequest.dto.api.external.response;

import java.util.List;

/**
 * 요청한 작품 번호 목록 — 오름차순.
 *
 * <p>요청 시각을 싣지 않는다. 화면은 버튼 모양(요청함 여부)만 그리고, 시각은 어드민 집계에서만 쓴다.
 *
 * @param animeIds 요청이 없으면 빈 배열
 */
public record GuideRequestListResponse(List<Long> animeIds) {}
