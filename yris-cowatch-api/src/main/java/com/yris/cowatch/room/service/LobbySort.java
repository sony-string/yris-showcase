package com.yris.cowatch.room.service;

import java.util.Arrays;
import java.util.Optional;

/**
 * 로비 정렬 — 어느 점수 집합을 어느 방향으로 읽을지.
 *
 * <p>시청자 점수에는 방 일련번호가 섞여 있어 같은 시청자 수끼리는 많은 순에서 나중에 생긴 방이, 적은 순에서 먼저 생긴 방이 앞에 온다.
 */
enum LobbySort {
  VIEWER_COUNT_DESC("viewer_count_desc", true, true),
  VIEWER_COUNT_ASC("viewer_count_asc", true, false),
  CREATED_AT_DESC("created_at_desc", false, true);

  static final LobbySort DEFAULT = VIEWER_COUNT_DESC;

  private final String apiValue;
  private final boolean byViewers;
  private final boolean descending;

  LobbySort(String apiValue, boolean byViewers, boolean descending) {
    this.apiValue = apiValue;
    this.byViewers = byViewers;
    this.descending = descending;
  }

  /** API 값의 정렬. 모르는 값이면 빈 값 — 요청 형식 검사를 지난 값이라 실제로는 오지 않는다. */
  static Optional<LobbySort> of(String apiValue) {
    return Arrays.stream(values()).filter(s -> s.apiValue.equals(apiValue)).findFirst();
  }

  String apiValue() {
    return apiValue;
  }

  boolean byViewers() {
    return byViewers;
  }

  boolean descending() {
    return descending;
  }
}
