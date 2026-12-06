package com.yris.admin.reveal.dto.interdomain.command;

import java.util.List;

/**
 * 공개 회차 저장 — 묶음 줄 전부를 싣고 바꿀 줄만 새 값을 갖는다.
 *
 * @param animeId 대상 작품
 * @param groupRef 경로의 묶음 참조 — 해독 전 원문이다
 * @param rows 묶음 줄 — 검증 전 원문이라 {@code null}일 수 있다
 * @param reason 사유 — 검증 전 원문이다
 * @param actorName 저장한 사람 — 세션에서 온다
 */
public record SaveNameRevealCommand(
    long animeId, String groupRef, List<Row> rows, String reason, String actorName) {

  /**
   * 줄 하나 — 열 때 본 값을 되돌려 보내 그사이 바뀐 줄을 계약이 가려낸다.
   *
   * @param nameKey 이름 키
   * @param seenRevealStart 열 때 본 공개 회차. {@code null}은 끝까지 가림이다
   * @param seenBasis 열 때 본 근거. 근거가 없었으면 {@code null}이다
   * @param change 이 줄을 바꾸는가. {@code null}은 바꾸지 않는다
   * @param revealStart 새 공개 회차. {@code null}은 끝까지 가림이다 — 바꾸지 않는 줄이면 읽지 않는다
   */
  public record Row(
      String nameKey,
      Integer seenRevealStart,
      String seenBasis,
      Boolean change,
      Integer revealStart) {}
}
