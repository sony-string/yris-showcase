package com.yris.admin.publish.dto.api.external.response;

import java.util.List;

/**
 * 블록 게시 결과 — <strong>부분 실패도 200</strong>이다(SD-4).
 *
 * <p>실패를 상태코드로 말하지 않는 이유는 한 실행이 여러 결과를 내기 때문이다. 여섯 중 넷이 나갔는데 4xx·5xx를 내면 화면은 아무것도 안 나간 줄 알고, 그 오해를
 * 되돌릴 재료가 응답에 없다.
 *
 * @param published 올라가고 마킹까지 끝난 뷰 키
 * @param failed 실패한 항목. 비어 있는 것이 정상 경로다
 * @param publishedCeiling 실행 뒤 다시 센 게시 상한. 상한 업로드가 실패했으면 {@code null}
 */
public record BlockPublishResponse(
    List<String> published, List<Failure> failed, Integer publishedCeiling) {

  /**
   * 실패한 항목 하나.
   *
   * @param viewKey 대상 뷰 키. 상한 갱신 실패에서는 작품 메타 아이템의 키가 들어간다
   * @param reason 실패 분류 코드 — 원인 판정을 서버가 대신 하지 않는다
   */
  public record Failure(String viewKey, String reason) {}
}
