package com.yris.admin.review.dto.interdomain.result;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 사실 목록 쓰기 결과.
 *
 * @param commandIds 적재한 명령 — 항목 순
 * @param replaced 취소한 대기 명령 — 적재 시각순
 */
public record FactCommandResult(List<UUID> commandIds, List<Replaced> replaced) {

  /**
   * 대신한 명령 하나.
   *
   * @param commandId 명령 식별자
   * @param actorName 그 명령의 적재자
   * @param createdAt 적재 시각
   * @param mine 이 요청의 행위자가 적재했는가
   * @param label 대기 명령 표면과 같은 이름표
   */
  public record Replaced(
      UUID commandId, String actorName, Instant createdAt, boolean mine, String label) {}
}
