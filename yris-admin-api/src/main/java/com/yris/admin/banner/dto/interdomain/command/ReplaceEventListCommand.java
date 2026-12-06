package com.yris.admin.banner.dto.interdomain.command;

import java.util.List;

/**
 * 이벤트 목록 통째 교체. 목록·항목 모두 검증 전 원문이다 — 선검증은 service가 진다.
 *
 * @param items 넣을 카드 — 배열 순서가 곧 목록 순서다
 * @param actorName 조작한 어드민 — 세션에서 온다
 */
public record ReplaceEventListCommand(List<Item> items, String actorName) {

  /** 카드 한 장 — 원문 그대로. */
  public record Item(Long bannerId, Boolean isNew) {}
}
