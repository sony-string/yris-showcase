package com.yris.admin.glossary.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 표기 등재 목록 — <strong>전량</strong>이다.
 *
 * <p>필터·표기 검색·쪽 나누기·잔량 계수를 서버가 하지 않는다. 그 넷이 전부 이미 받은 배열 위의 계산이라, 전량을 한 번 내리면 화면의 필터 전환이 네트워크 없이
 * 끝난다.
 *
 * @param items 등재 행 전량 — 노출 빈도 내림차순, 동률은 엔티티 식별자 오름차순
 */
public record GlossaryListResult(List<Entry> items) {

  /**
   * 등재 한 줄 — 뷰 컬럼을 가공 없이 싣고 서버가 명령 축 2값을 더한다.
   *
   * <p>교정 입력에 필요한 재료(현재 표기·매칭 단계·이전 표기 목록)가 이 행에 이미 있어 교정 패널 전용 조회를 두지 않는다.
   *
   * @param entityId 교정·철회가 대상을 지목하는 키
   * @param animeId 이 등재가 속한 작품
   * @param surfaceEn 원문에서 뽑힌 영어 원 표면
   * @param displayKo 확정된 한국어 표기. {@code null}이면 표기 미확보이며 임의 값으로 채우지 않는다
   * @param person 인물 등재인지 비인물(용어) 등재인지
   * @param provenance 표기의 유래 — 계약이 준 문자열 그대로다
   * @param matchStage 표기를 얻은 단계 — 계약이 준 문자열 그대로다
   * @param exposureCount 노출 횟수. 목록 정렬 키이자 교정 우선순위의 근거다
   * @param firstAppearanceOrdinal 처음 등장한 <strong>통산</strong> 회차. 참조된 적이 없으면 {@code null}이다
   * @param canonConflict 정본 모순이 관측됐을 때의 수렴본. 없으면 {@code null}이다
   * @param needsReview 사람이 봐야 하는 행인가 — 판정식은 계약 뷰가 소유한다
   * @param withdrawn 철회 판정이 걸려 있는가
   * @param withdrawnAt 철회를 처음 찍은 시각
   * @param withdrawnBy 철회한 어드민 이름
   * @param withdrawReason 철회 사유
   * @param supersededDisplayKo 교정으로 밀려난 옛 표기 목록 — <strong>마지막 원소가 직전까지 쓰이던 표기</strong>다
   * @param correctionPending 그 등재에 미소화 표기 교정 명령이 걸려 있는가
   * @param pendingDisplayKo 적재해 둔 교정값. 대기가 없으면 {@code null}이다
   */
  public record Entry(
      String entityId,
      long animeId,
      String surfaceEn,
      String displayKo,
      boolean person,
      String provenance,
      String matchStage,
      int exposureCount,
      Integer firstAppearanceOrdinal,
      String canonConflict,
      boolean needsReview,
      boolean withdrawn,
      Instant withdrawnAt,
      String withdrawnBy,
      String withdrawReason,
      List<String> supersededDisplayKo,
      boolean correctionPending,
      String pendingDisplayKo) {}
}
