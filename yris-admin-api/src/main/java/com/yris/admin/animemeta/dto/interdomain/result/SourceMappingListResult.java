package com.yris.admin.animemeta.dto.interdomain.result;

import java.util.List;

/**
 * 소스 매핑 목록 — 붙은 것과 검수 필요를 <strong>함께</strong> 싣는 전량이다.
 *
 * <p>갈래로 미리 거르지 않는 것이 이 표면의 존재 이유다. 「정상이라 볼 것이 없다」와 「아직 확인하지 않았다」가 화면에서 구분되려면 붙은 행도 보여야 한다.
 *
 * @param items 소스 항목 전량 — 소스·소스측 키 순
 * @param totalCount 소스 항목 수. 미처리 건수가 아니다 — 그것은 잔량 지표가 따로 센다
 */
public record SourceMappingListResult(List<SourceMapping> items, int totalCount) {

  /**
   * 소스 항목 한 줄.
   *
   * @param source 소스 어댑터 이름
   * @param sourceKey 소스측 항목 식별자 — 확정 요청이 이 값을 그대로 되돌려준다
   * @param mappingState 매핑 갈래. 처리해야 할 일이라는 뜻은 미해소 갈래에만 붙는다
   * @param episodeOrdinal 붙은 통산 회차. 아직 못 붙었으면 {@code null}이다
   * @param marker 실패 갈래 코드 — <strong>문자열 그대로</strong> 싣는다. 사람 말로 옮기는 것은 화면 몫이고, 계약에 갈래가 하나 늘어도 목록이
   *     무너지지 않아야 한다
   * @param correctionChannel 누가 붙였는지. 아직 못 붙은 행은 {@code null}이다
   * @param sourceTitleEn 소스가 보여 준 원어 제목 스냅샷 — 회차 제목의 정본이 아니다
   * @param sourceTitleKo 소스가 보여 준 한국어 제목 스냅샷
   * @param sourceAirDate 소스가 보여 준 방영일 표기 — 연도만·빈 값도 그대로 온다
   * @param commandPending 확정 명령이 적재됐고 아직 소화되지 않았는가 — 같은 행을 두 번 확정하지 않게 하는 표시다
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
