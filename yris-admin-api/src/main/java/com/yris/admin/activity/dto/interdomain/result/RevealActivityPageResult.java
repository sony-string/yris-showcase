package com.yris.admin.activity.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 공개 회차 변경 기록 한 쪽.
 *
 * @param items 이 쪽의 행 — 시각 내림 → 변경 번호 내림
 * @param page 1부터 센 쪽 번호
 * @param size 쪽 크기
 * @param totalCount 작품 전체 변경 기록 수
 */
public record RevealActivityPageResult(List<Row> items, int page, int size, long totalCount) {

  public RevealActivityPageResult {
    items = items == null ? List.of() : List.copyOf(items);
  }

  /**
   * 변경 기록 한 줄 — 계약 열을 그대로 옮긴다.
   *
   * @param changeId 변경 번호
   * @param nameKey 이름 키
   * @param groupKey 기록 당시의 묶음 키
   * @param kind 줄의 종류
   * @param surface 줄의 대표 표기. 정책 줄이 지워졌으면 {@code null}
   * @param changeKind {@code save} · {@code revert} · {@code pin_released}
   * @param before 바뀌기 전 공개 회차. {@code null}은 끝까지 가림이다
   * @param after 바뀐 뒤 공개 회차
   * @param beforeBasis 바뀌기 전 근거
   * @param afterBasis 바뀐 뒤 근거
   * @param addedSurfaces 고정이 풀린 까닭인 늘어난 표기 — 그 밖은 빈 목록
   * @param actor 세션 계정 id 또는 {@code pipeline}
   * @param reason 사유. 고정 풀림은 {@code null}
   * @param jobId 고정을 푼 잡. 사람의 변경은 {@code null}
   * @param createdAt 기록 시각
   */
  public record Row(
      long changeId,
      String nameKey,
      String groupKey,
      String kind,
      String surface,
      String changeKind,
      Integer before,
      Integer after,
      String beforeBasis,
      String afterBasis,
      List<String> addedSurfaces,
      String actor,
      String reason,
      String jobId,
      Instant createdAt) {

    public Row {
      addedSurfaces = addedSurfaces == null ? List.of() : List.copyOf(addedSurfaces);
    }
  }
}
