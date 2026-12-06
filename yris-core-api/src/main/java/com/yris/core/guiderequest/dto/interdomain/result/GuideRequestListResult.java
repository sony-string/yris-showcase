package com.yris.core.guiderequest.dto.interdomain.result;

import java.util.List;

/**
 * 요청자가 요청한 작품 번호 — 오름차순.
 *
 * @param animeIds 요청이 없으면 빈 목록
 */
public record GuideRequestListResult(List<Long> animeIds) {

  public GuideRequestListResult {
    animeIds = List.copyOf(animeIds);
  }
}
