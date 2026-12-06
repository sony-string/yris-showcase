package com.yris.admin.reveal.dto.api.external.request;

import java.util.List;

/**
 * {@code POST /v1/anime/{animeId}/name-reveals/{groupRef}/revert} 본문 — 묶음 줄 전부를 싣고 되돌릴 고정 줄만 {@code
 * revert}가 참이다.
 *
 * @param rows 묶음 줄
 * @param reason 사유
 */
public record NameRevealRevertRequest(List<Row> rows, String reason) {

  /**
   * 줄 하나.
   *
   * @param nameKey 이름 키
   * @param seenRevealStart 상세에서 본 공개 회차
   * @param seenBasis 상세에서 본 근거
   * @param revert 이 줄을 자동값으로 되돌리는가
   */
  public record Row(String nameKey, Integer seenRevealStart, String seenBasis, Boolean revert) {}
}
