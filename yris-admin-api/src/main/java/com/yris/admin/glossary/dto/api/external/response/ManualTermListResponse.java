package com.yris.admin.glossary.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 수기 사전 목록 응답 — 계약 뷰 컬럼을 가공 없이 싣는다. 철회분도 빠지지 않는다.
 *
 * @param items 수기 사전 행 전량. 서버가 확정한 순서 그대로다
 */
public record ManualTermListResponse(List<ManualTerm> items) {

  /**
   * 수기 사전 한 줄 — 필드 뜻의 정본은 {@link
   * com.yris.admin.glossary.dto.interdomain.result.ManualTermListResult.ManualTerm}이다.
   *
   * @param animeId 이 등재가 속한 작품
   * @param surfaceEn 등재할 때 입력한 원 표면 — 철회가 되돌려받는 값이다
   * @param surfaceKey 정규화 표면. 유일성 축이다
   * @param displayKo 사람이 확정한 한국어 표기
   * @param actorName 등재하거나 교정한 어드민 이름
   * @param createdAt 최초 등재 시각
   * @param updatedAt 마지막 등재·교정 시각
   * @param isWithdrawn 철회 상태인가
   * @param withdrawnAt 철회를 찍은 시각
   * @param withdrawnBy 철회한 어드민 이름
   * @param withdrawReason 철회 사유
   */
  public record ManualTerm(
      long animeId,
      String surfaceEn,
      String surfaceKey,
      String displayKo,
      String actorName,
      Instant createdAt,
      Instant updatedAt,
      boolean isWithdrawn,
      Instant withdrawnAt,
      String withdrawnBy,
      String withdrawReason) {}
}
