package com.yris.admin.anime.dto.api.external.response;

import java.util.List;

/** 작품 관리 목록 한 묶음 — 형태 정본은 ARCH-FDH-135 §5. {@code nextCursor}는 마지막 묶음이면 {@code null}이다. */
public record AnimeManagePageResponse(List<Item> items, Long nextCursor) {

  public record Item(
      long animeId, String displayTitle, List<String> incompleteReasons, boolean withdrawn) {}
}
