package com.yris.admin.review.dto.interdomain.query;

import java.util.List;

/**
 * 사실 목록 조회 조건 — <strong>검증 전 문자열 그대로</strong> 받는다(근거는 {@link ReviewQueueQuery}와 같다).
 *
 * @param animeId 대상 작품
 * @param episode 회차 거름. {@code null}이면 걸지 않는다
 * @param block 블록 거름. {@code null}이면 걸지 않는다
 * @param subjects 고를 대상(저장 키 또는 대표 키). 비면 전 대상이다
 * @param risk 위험 거름. {@code null}이면 걸지 않는다
 * @param cursor 앞 쪽이 준 커서. {@code null}이면 첫 쪽이다
 * @param size 쪽 크기. {@code null}이면 기본값이다
 */
public record FactListQuery(
    long animeId,
    String episode,
    String block,
    List<String> subjects,
    String risk,
    String cursor,
    String size) {

  public FactListQuery {
    subjects = subjects == null ? List.of() : List.copyOf(subjects);
  }
}
