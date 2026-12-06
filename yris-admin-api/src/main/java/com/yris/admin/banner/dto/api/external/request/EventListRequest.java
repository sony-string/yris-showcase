package com.yris.admin.banner.dto.api.external.request;

import java.util.List;

/**
 * 이벤트 목록 통째 교체 {@code {items}} — 배열 순서가 곧 목록 순서(1부터)다. 빈 배열은 모두 빼기다(core-web #179).
 *
 * @param items 넣을 카드 — 원문 그대로
 */
public record EventListRequest(List<Item> items) {

  /** 카드 한 장 — 사진 배너 하나와 그 NEW 배지. */
  public record Item(Long bannerId, Boolean isNew) {}
}
