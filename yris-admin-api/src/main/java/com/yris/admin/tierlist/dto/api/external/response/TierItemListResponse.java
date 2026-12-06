package com.yris.admin.tierlist.dto.api.external.response;

import java.util.List;

/** 작품 풀 한 쪽 — {@code total}은 상태·검색어를, {@code counts}는 검색어만 건 개수다. */
public record TierItemListResponse(List<TierItemResponse> items, long total, Counts counts) {

  /** DELETED를 뺀 상태별 개수. */
  public record Counts(long all, long active, long archived) {}
}
