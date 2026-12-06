package com.yris.admin.overview.dto.api.external.response;

import java.time.Instant;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * 실행 이력 — 그 작품의 잡 전량이 발주 시각 역순으로 온다. 페이징이 없다.
 *
 * @param items 잡 전량
 */
public record JobListResponse(List<JobRow> items) {

  /**
   * 잡 한 건.
   *
   * <p><strong>단계 상태 사전은 계약 원문 그대로다.</strong> 서버가 키를 손대지 않으므로 계약이 단계를 늘려도 이 응답은 그대로 서고, 화면은 아홉 키가 늘
   * 다 실린다는 계약 위에서 결손 분기 없이 순회한다.
   *
   * <p><strong>구간은 값과 표식 한 쌍이라 상태가 셋이다</strong> — 정상 구간 / {@code null}(아직 말할 수 없음) / 공집합(신규 회차 0인
   * 명령 소화 전용 잡). 공집합 잡은 누적 요청 합성과 진행 총합 셈에서 빠져야 해서 {@code null}과 뭉뚱그리면 안 된다.
   *
   * @param jobId 잡 식별자 — 취소가 지목하는 값이다
   * @param jobType 잡 종류. 계약 어휘라 문자열이다
   * @param status 잡의 종단 상태 — 성패는 이 값만이 답한다
   * @param stageStates 단계 상태 사전 — 단계 이름은 계약 원문, 단계별 수치 이름은 API 표기
   * @param failureReason 실패 사유(마스킹된 요약)
   * @param requestedRange 발주가 요청한 구간
   * @param requestedIsEmpty 신규 회차 0 발주라는 표식
   * @param effectiveRange 실제로 처리한 구간
   * @param effectiveIsEmpty 실제 처리분도 공집합이었다는 표식. 미종료 잡은 {@code null}
   * @param traceUrl 관측 도구로 바로 여는 완성 주소
   * @param queuedAt 발주 시각
   * @param cancelRequestedAt 취소 요청 접수 시각. 찍혀 있어도 상태는 여전히 실행 중일 수 있다
   * @param cancelRequestedBy 취소를 요청한 어드민 이름
   */
  public record JobRow(
      String jobId,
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
