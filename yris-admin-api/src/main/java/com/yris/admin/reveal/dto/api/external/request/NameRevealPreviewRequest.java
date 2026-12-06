package com.yris.admin.reveal.dto.api.external.request;

import java.util.List;

/**
 * {@code POST /v1/anime/{animeId}/name-reveals/{groupRef}/preview} 본문 — 저장과 같은 줄, 사유 없음.
 *
 * @param rows 묶음 줄
 */
public record NameRevealPreviewRequest(List<NameRevealSaveRequest.Row> rows) {}
