package com.yris.admin.glossary.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 표기 등재 목록 응답 — 계약 뷰 컬럼을 가공 없이 싣고 서버가 명령 축 2값을 더한다.
 *
 * <p>잔량 계수를 함께 내리지 않는다. 세는 규칙이 서버와 화면 두 벌로 서면 칩 숫자와 행 수가 어긋나는데, 좁히기가 이미 화면 몫이라 세는 자리도 화면 하나여야 한다.
 *
 * <p>명령 번호를 싣지 않는다 — 회수가 등재를 지목하므로 화면이 명령을 가리킬 일이 없다.
 *
 * @param items 등재 행 전량. 서버가 확정한 순서 그대로이며 화면이 다시 정렬하지 않는다
 */
public record GlossaryListResponse(List<Entry> items) {

  /**
   * 등재 한 줄 — 필드 뜻의 정본은 {@link
   * com.yris.admin.glossary.dto.interdomain.result.GlossaryListResult.Entry}다.
   *
   * @param entityId 교정·철회가 대상을 지목하는 키
   * @param animeId 이 등재가 속한 작품
   * @param surfaceEn 원문에서 뽑힌 영어 원 표면
   * @param displayKo 확정된 한국어 표기. {@code null}이면 표기 미확보다
   * @param isPerson 인물 등재인지 비인물(용어) 등재인지
   * @param provenance 표기의 유래 — 닫힌 열거가 아니다
   * @param matchStage 표기를 얻은 단계 — 닫힌 열거가 아니다
   * @param exposureCount 노출 횟수
   * @param firstAppearanceOrdinal 처음 등장한 통산 회차
   * @param canonConflict 정본 모순의 수렴본
   * @param needsReview 사람이 봐야 하는 행인가
   * @param isWithdrawn 철회 판정이 걸려 있는가
   * @param withdrawnAt 철회를 처음 찍은 시각
   * @param withdrawnBy 철회한 어드민 이름
   * @param withdrawReason 철회 사유
   * @param supersededDisplayKo 밀려난 옛 표기 목록 — 마지막 원소가 직전까지 쓰이던 표기다
   * @param correctionPending 미소화 표기 교정 명령이 걸려 있는가
   * @param pendingDisplayKo 적재해 둔 교정값
   */
  public record Entry(
      String entityId,
      long animeId,
      String surfaceEn,
      String displayKo,
      boolean isPerson,
      String provenance,
      String matchStage,
      int exposureCount,
      Integer firstAppearanceOrdinal,
      String canonConflict,
      boolean needsReview,
      boolean isWithdrawn,
      Instant withdrawnAt,
      String withdrawnBy,
      String withdrawReason,
      List<String> supersededDisplayKo,
      boolean correctionPending,
      String pendingDisplayKo) {}
}
