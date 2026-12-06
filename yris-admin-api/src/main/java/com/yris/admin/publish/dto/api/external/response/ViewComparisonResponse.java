package com.yris.admin.publish.dto.api.external.response;

import java.time.Instant;
import tools.jackson.databind.JsonNode;

/**
 * 판 비교 — 왼쪽은 게시 축, 오른쪽은 활성 판이다(FR-18 · US-6).
 *
 * <p><strong>필드 이름이 계약이다.</strong> 왼쪽을 {@code current}로 부르는 것은 같은 화면의 게시 축 응답이 같은 개념을 이미 {@code
 * rows[].currentPublished}로 부르기 때문이다(ARCH-FDH-146 §5.1) — 형제 엔드포인트가 같은 것을 다르게 부르면 화면이 두 어휘를 들고 다니게
 * 된다.
 *
 * <p><strong>오른쪽은 비지 않는다.</strong> 그 뷰가 아직 만들어지지 않았으면 빈 오른쪽을 내려보내는 대신 400으로 거절한다 — 화면의 스키마가 오른쪽을
 * 필수로 받고, 실제로 그 조합은 화면에서 도달할 수 없다(비교 버튼은 표에 선 행에만 붙고, 그 행이 곧 활성 판의 존재 증거다).
 *
 * @param blockType 어느 블록의 판인가 — 질의값을 정규화해 되돌린다. 응답만 보고도 무엇의 본문인지 알 수 있게 한다
 * @param current 지금 나가 있는 판. 한 번도 안 나갔으면 {@code null}이다(US-6.2)
 * @param active 지금 유효한 판. {@code null}이 아니다
 */
public record ViewComparisonResponse(String blockType, Side current, Side active) {

  /**
   * 한쪽 본문.
   *
   * @param version 판 번호
   * @param status 그 판의 상태
   * @param publishedAt 그 판이 나간 시각. 왼쪽에서는 비지 않고, 오른쪽은 아직 안 나간 판이면 {@code null}이다
   * @param payload 본문 전문 — 서버가 손대지 않은 그대로다
   */
  public record Side(int version, String status, Instant publishedAt, JsonNode payload) {}
}
