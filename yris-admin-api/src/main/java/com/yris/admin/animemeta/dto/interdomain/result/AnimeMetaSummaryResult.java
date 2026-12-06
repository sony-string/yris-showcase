package com.yris.admin.animemeta.dto.interdomain.result;

/**
 * 탭 상단 한 장 — 작품 제목 4축과 처리 대상 잔량, 그리고 반영 실행을 열 수 있는가.
 *
 * <p>제목 축 중 한국어만 {@link AnimeMetaTitleResult}인 것은 계약이 유래를 싣는 작품 축 값이 그것 하나이기 때문이다. 나머지 셋은 값만 있고,
 * 화면에 교정 입력도 두지 않는다 — 파이프라인에 수기 표지를 남길 수 없어 서빙에만 고친 값은 다음 메타 게시가 되돌린다.
 *
 * @param titleKo 작품 한국어 제목과 그 수집 방식
 * @param titleNative 원어(일본어) 제목 — 읽기 전용
 * @param titleRomaji 로마자 제목 — 읽기 전용
 * @param titleEnglish 영어 제목 — 읽기 전용
 * @param pending 처리 대상 잔량 3종
 * @param applyAvailable 수집분 반영을 열 수 있는가 — 서빙 축에 회차 행이 하나라도 있으면 참이다
 */
public record AnimeMetaSummaryResult(
    AnimeMetaTitleResult titleKo,
    String titleNative,
    String titleRomaji,
    String titleEnglish,
    String englishServing,
    boolean englishDiverged,
    Pending pending,
    boolean applyAvailable) {

  /**
   * 남은 처리 대상 — 세 숫자가 각각 다른 행동을 부른다.
   *
   * @param titleKoMissing 한국어 제목이 아직 없는 칸의 수. <strong>작품 제목은 대표 행만 센다</strong> — 계약이 회차 행에도 그 사실을
   *     싣지만 그것은 작품의 사실이라 함께 세면 회차 수만큼 부푼다
   * @param notApplied 수집값이 서빙에 닿지 않은 회차 수 — 반영 실행으로 0이 되는 수다. 서빙 회차 행 자체가 없는 회차는 반영으로 풀리지 않아 세지 않는다
   * @param sourceMappingUnresolved 아직 회차에 붙지 못한 소스 항목 수. 소화 대기 중인 행도 아직 확정 전이라 포함한다
   */
  public record Pending(long titleKoMissing, long notApplied, long sourceMappingUnresolved) {}
}
