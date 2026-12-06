package com.yris.admin.review.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 사실 목록 쓰기 응답 — 적재한 명령과 대신한(취소한) 대기 명령.
 *
 * @param commandIds 적재한 명령 식별자 — 항목 순. 되돌림만 있었으면 비어 있다
 * @param replaced 이 요청이 취소한 대기 명령 — 적재 시각순
 */
public record FactCommandResponse(List<String> commandIds, List<Replaced> replaced) {

  /**
   * 대신한 명령 하나.
   *
   * @param commandId 명령 식별자
   * @param actorName 그 명령의 적재자
   * @param createdAt 적재 시각
   * @param mine 이 요청의 행위자가 적재한 명령인가
   * @param label 대기 명령 표면과 같은 이름표
   */
  public record Replaced(
      String commandId, String actorName, Instant createdAt, boolean mine, String label) {}
}
