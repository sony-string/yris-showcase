package com.yris.admin.overview.dto.interdomain.result;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * 실행 이력 카드가 그리는 값 전부 — 그 작품의 잡 전량이 시간 역순으로 실린다.
 *
 * <p>상한도 페이징도 없다. 잡이 작품당 수십 건 규모이고 화면이 행을 접어 그리므로, 스크롤만으로 전 이력 탐색이 끝나는 편이 «더보기» 상태를 관리하는 것보다 싸다.
 *
 * @param items 잡 전량 — 발주 시각 역순이다
 */
public record JobHistoryResult(List<Item> items) {

  public JobHistoryResult {
    items = items == null ? List.of() : List.copyOf(items);
  }

  /**
   * 잡 한 건.
   *
   * <p><strong>구간은 값과 표식 한 쌍이라 상태가 셋이다</strong> — 정상 구간 / 비어 있음(아직 말할 수 없음) / 공집합(신규 회차 0인 명령 소화 전용
   * 잡). 공집합 잡은 누적 요청 합성과 진행 총합 셈에서 빠져야 해서 «비어 있음»과 뭉뚱그리면 안 된다.
   *
   * @param jobId 잡 식별자 — 취소가 지목하는 값이다
   * @param jobType 잡 종류. 계약 어휘라 문자열로 나른다
   * @param status 잡의 종단 상태 — 성패는 이 값만이 답한다
   * @param stageStates 단계 상태 사전. 단계 이름은 계약 원문 그대로이고 단계별 수치 이름만 API 표기다
   * @param failureReason 실패 사유(마스킹된 요약). 비어 있으면 기록되지 않았다
   * @param requestedRange 발주가 요청한 구간. {@code null}이면 구간을 지정하지 않은 발주다
   * @param requestedIsEmpty 신규 회차 0 발주라는 표식
   * @param effectiveRange 실제로 처리한 구간. {@code null}이면 아직 끝나지 않은 잡이다
   * @param effectiveIsEmpty 실제 처리분도 공집합이었다는 표식. 미종료 잡은 비어 있다
   * @param traceUrl 관측 도구로 바로 여는 완성 주소. 트레이스가 없거나 이 배포에 관측 도구가 없으면 {@code null}이다
   * @param queuedAt 발주 시각 — 목록의 정렬 축이다
   * @param cancelRequestedAt 취소 요청 접수 시각. 찍혀 있어도 상태는 여전히 실행 중일 수 있다
   * @param cancelRequestedBy 취소를 요청한 어드민 이름
   */
  public record Item(
      UUID jobId,
      String jobType,
      String status,
      JsonNode stageStates,
      String failureReason,
      EpisodeRange requestedRange,
      boolean requestedIsEmpty,
      EpisodeRange effectiveRange,
      Boolean effectiveIsEmpty,
      String traceUrl,
      Instant queuedAt,
      Instant cancelRequestedAt,
      String cancelRequestedBy) {}

  /**
   * 회차 구간.
   *
   * @param start 시작 통산 회차
   * @param end 끝 통산 회차
   */
  public record EpisodeRange(int start, int end) {}
}
