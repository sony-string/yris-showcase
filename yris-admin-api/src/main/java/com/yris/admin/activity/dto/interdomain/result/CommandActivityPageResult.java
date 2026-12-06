package com.yris.admin.activity.dto.interdomain.result;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 명령 기록 한 페이지와 작품 전체 요약.
 *
 * <p>정렬은 조회가 이미 끝냈다 — 여기서 다시 손대면 서버가 두 곳에서 순서를 정하게 되고, 페이지를 넘길 때 행이 중복되거나 빠지는 형태로만 드러난다.
 *
 * @param items 이 페이지의 행
 * @param page 1부터 세는 현재 페이지 번호
 * @param size 한 페이지에 담기는 행 수
 * @param totalCount 필터 결과 전체 건수 — 번호 페이지네이션이 이 값으로 선다
 * @param summary 작품 전체 기준 요약 셋 — 필터를 보지 않는다
 */
public record CommandActivityPageResult(
    List<Row> items, int page, int size, long totalCount, Summary summary) {

  public CommandActivityPageResult {
    items = items == null ? List.of() : List.copyOf(items);
  }

  /**
   * 명령 한 줄 — 뷰 컬럼 16종 그대로에 서버가 조립한 대상 라벨 하나.
   *
   * <p>{@code jsonb} 세 칸은 JSON 원문 문자열이다 — 응답이 그대로 JSON 값으로 싣는다. 유형·상태는 문자열이다(계약이 값을 늘려도 목록이 서야 한다).
   *
   * @param targetLabel 사람이 읽는 대상 한 줄 — 조립기가 폴백까지 처리하므로 비어 있지 않다
   */
  public record Row(
      UUID commandId,
      long animeId,
      String commandType,
      String targetKey,
      String correction,
      String prior,
      String instruction,
      String reason,
      String actorName,
      Instant createdAt,
      boolean fulfilled,
      Instant fulfilledAt,
      Instant canceledAt,
      String canceledBy,
      String cancelReason,
      String activityState,
      String targetLabel) {}

  /**
   * 작품 전체 요약 셋.
   *
   * @param totalCount 전체 명령 건수
   * @param openCount 소화 대기 건수
   * @param canceledCount 취소 건수
   */
  public record Summary(long totalCount, long openCount, long canceledCount) {}
}
