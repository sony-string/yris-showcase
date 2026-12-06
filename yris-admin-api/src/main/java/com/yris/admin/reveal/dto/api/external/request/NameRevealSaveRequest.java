package com.yris.admin.reveal.dto.api.external.request;

import java.util.List;

/**
 * {@code PUT /v1/anime/{animeId}/name-reveals/{groupRef}} 본문 — 묶음 줄 전부를 싣고 바꿀 줄만 {@code change}가
 * 참이다.
 *
 * <p>검증은 서비스가 한다 — 애노테이션 검증은 오류 카탈로그의 슬러그를 잃는다. 행위자는 본문으로 받지 않는다(세션에서 온다).
 *
 * @param rows 묶음 줄
 * @param reason 사유
 */
public record NameRevealSaveRequest(List<Row> rows, String reason) {

  /**
   * 줄 하나.
   *
   * @param nameKey 이름 키
   * @param seenRevealStart 상세에서 본 공개 회차
   * @param seenBasis 상세에서 본 근거
   * @param change 이 줄을 바꾸는가
   * @param revealStart 새 공개 회차. {@code null}은 끝까지 가림이다
   */
  public record Row(
      String nameKey,
      Integer seenRevealStart,
      String seenBasis,
      Boolean change,
      Integer revealStart) {}
}
