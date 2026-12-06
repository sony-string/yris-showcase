package com.yris.admin.animemeta.dto.api.external.response;

import java.util.List;

/**
 * 소스 매핑 목록 — 붙은 것과 검수 필요를 함께 싣는 전량이다.
 *
 * @param items 소스 항목 전량 — 소스·소스측 키 순
 * @param totalCount 소스 항목 수. <strong>미처리 건수가 아니다</strong> — 이 표면은 대기 큐가 아니라 매핑 상태 전체다
 */
public record SourceMappingListResponse(List<SourceMapping> items, int totalCount) {

  /**
   * 소스 항목 한 줄.
   *
   * @param source 소스 어댑터 이름
   * @param sourceKey 소스측 항목 식별자
   * @param mappingState 매핑 갈래
   * @param episodeOrdinal 붙은 통산 회차. 아직 못 붙었으면 {@code null}이다
   * @param marker 실패 갈래 코드 — 계약이 준 문자열 그대로다
   * @param correctionChannel 누가 붙였는지
   * @param sourceTitleEn 소스가 보여 준 원어 제목 스냅샷
   * @param sourceTitleKo 소스가 보여 준 한국어 제목 스냅샷
   * @param sourceAirDate 소스가 보여 준 방영일 표기
   * @param commandPending 확정 명령이 소화를 기다리는가
   * @param pendingOrdinal 대기 중인 명령이 지정한 통산 회차. 대기가 없으면 {@code null}이다
   */
  public record SourceMapping(
      String source,
      String sourceKey,
      String mappingState,
      Integer episodeOrdinal,
      String marker,
      String correctionChannel,
      String sourceTitleEn,
      String sourceTitleKo,
      String sourceAirDate,
      boolean commandPending,
      Integer pendingOrdinal) {}
}
