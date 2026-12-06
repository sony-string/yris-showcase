package com.yris.admin.publish.dto.interdomain.result;

import java.util.List;

/**
 * 블록 게시 결과 — <strong>부분 실패도 성공 응답</strong>이다(SD-4 · FR-12).
 *
 * <p>성공분을 되돌리지 않는 것이 계약이다. 두 스토어에 걸친 실행이라 원자성이 원리적으로 불가능하고(D-1 · D-9), 되돌리려는 시도 자체가 «이미 나간 게시본을 다시
 * 내리는» 또 하나의 실패 가능한 쓰기가 된다. 그래서 실패는 사유와 함께 <strong>목록으로</strong> 나가고 재시도는 같은 경로를 다시 부르는 일이다.
 *
 * @param published 올라가고 마킹까지 끝난 뷰 키
 * @param failed 실패한 항목 — 뷰마다 사유가 붙는다. 상한 갱신 실패도 한 항목으로 여기 든다
 * @param publishedCeiling 실행 뒤 다시 센 게시 상한. <strong>상한 업로드가 실패하면 {@code null}</strong>이다
 */
public record BlockPublishResult(
    List<String> published, List<Failure> failed, Integer publishedCeiling) {

  /**
   * 실패한 항목 하나.
   *
   * @param viewKey 대상 뷰 키. 상한 갱신 실패에서는 <strong>작품 메타 아이템의 키</strong>가 들어가 뷰 항목과 구분된다
   * @param reason 실패 분류 코드 — 원인 판정을 서버가 대신 하지 않는다
   */
  public record Failure(String viewKey, String reason) {}
}
