package com.yris.admin.reveal.dto.interdomain.command;

import java.util.List;

/**
 * 자동값 되돌리기 — 묶음 줄 전부를 싣고 되돌릴 고정 줄만 표시한다.
 *
 * @param animeId 대상 작품
 * @param groupRef 경로의 묶음 참조 — 해독 전 원문이다
 * @param rows 묶음 줄 — 검증 전 원문이라 {@code null}일 수 있다
 * @param reason 사유 — 검증 전 원문이다
 * @param actorName 되돌린 사람 — 세션에서 온다
 */
public record RevertNameRevealCommand(
    long animeId, String groupRef, List<Row> rows, String reason, String actorName) {

  /**
   * 줄 하나.
   *
   * @param nameKey 이름 키
   * @param seenRevealStart 열 때 본 공개 회차. {@code null}은 끝까지 가림이다
   * @param seenBasis 열 때 본 근거. 근거가 없었으면 {@code null}이다
   * @param revert 이 줄을 자동값으로 되돌리는가. {@code null}은 되돌리지 않는다
   */
  public record Row(String nameKey, Integer seenRevealStart, String seenBasis, Boolean revert) {}
}
