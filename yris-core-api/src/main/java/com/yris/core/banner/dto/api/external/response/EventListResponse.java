package com.yris.core.banner.dto.api.external.response;

import java.util.List;

/** {@code GET /v1/event-list} 응답. */
public record EventListResponse(boolean hasNew, List<EventListItemResponse> items) {}
