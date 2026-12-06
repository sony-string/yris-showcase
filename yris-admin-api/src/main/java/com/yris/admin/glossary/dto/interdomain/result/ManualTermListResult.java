package com.yris.admin.glossary.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 수기 사전 목록 — <strong>전량</strong>이다. 철회분도 빠지지 않는다.
 *
 * <p>교정이 곧 같은 표면 재등재라, 지금 무슨 표기가 올라가 있는지를 보지 않으면 어드민은 무엇을 덮어쓰는지 모른 채 값을 넣게 된다.
 *
 * @param items 수기 사전 행 전량 — 최종 시각 내림차순, 동률은 정규화 표면 오름차순
 */
public record ManualTermListResult(List<ManualTerm> items) {

  /**
   * 수기 사전 한 줄.
   *
   * @param animeId 이 등재가 속한 작품
   * @param surfaceEn 등재할 때 입력한 원 표면 — 재등재·철회를 부를 때 넘기는 값이다
   * @param surfaceKey 정규화 표면. 같은 키면 같은 행이라 새 행이 생기지 않는다
   * @param displayKo 사람이 확정한 한국어 표기
   * @param actorName 등재하거나 교정한 어드민 이름. 최신 등록자 한 명만 남는다
   * @param createdAt 최초 등재 시각. 재등재로 갱신되지 않는다
   * @param updatedAt 마지막 등재·교정 시각 — 목록을 세우는 축이다
   * @param withdrawn 철회 상태인가. 재등재가 스탬프를 지우면 자동으로 풀린다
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
      boolean withdrawn,
      Instant withdrawnAt,
      String withdrawnBy,
      String withdrawReason) {}
}
