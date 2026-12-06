package com.yris.admin.activity.dto.api.external.response;

import com.yris.admin.common.dto.PageResponse;
import java.time.Instant;
import java.util.List;

/**
 * {@code GET /v1/anime/{animeId}/activities/reveals} 응답 — 공용 페이지 봉투 하나. 거름이 없어 봉투의 {@code
 * totalCount}가 곧 작품 전체 변경 기록 수다.
 *
 * @param page 이 쪽의 행과 쪽 정보
 */
public record RevealActivityPageResponse(PageResponse<RevealActivityRow> page) {

  /**
   * 변경 기록 한 줄 — 계약 열을 camelCase로. 종류·변경 종류·근거는 닫힌 열거로 검증하지 않는다 — 화면이 아는 값만 이름으로 바꾸고 나머지는 원값을 그린다.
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
   * @param addedSurfaces 고정이 풀린 까닭인 늘어난 표기
   * @param actor 세션 계정 id 또는 {@code pipeline}
   * @param reason 사유
   * @param jobId 고정을 푼 잡
   * @param createdAt 기록 시각
   */
  public record RevealActivityRow(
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
      Instant createdAt) {}
}
