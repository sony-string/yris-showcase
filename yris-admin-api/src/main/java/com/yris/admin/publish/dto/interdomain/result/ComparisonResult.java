package com.yris.admin.publish.dto.interdomain.result;

import java.time.Instant;
import tools.jackson.databind.JsonNode;

/**
 * 판 비교 — 왼쪽은 게시 축, 오른쪽은 활성 판이다(FR-18 · US-6).
 *
 * <p><strong>읽기 전용이다.</strong> 판 선택·되돌리기 수단을 이 경로에 두지 않는다(SD-8) — 판 축 조작의 소유자는 검수 화면(FDH-138)이고,
 * 여기에 수단을 두면 같은 축을 두 화면이 조작하게 된다.
 *
 * <p><strong>왼쪽 이름이 {@code current}인 것이 계약이다.</strong> 같은 개념을 게시 축 응답이 이미 {@code
 * rows[].currentPublished}로 부르므로(ARCH-FDH-146 §5.1), 같은 화면의 형제 엔드포인트가 같은 어휘를 써야 한다. 두 문서 어디에도 이 자리의
 * 필드 이름을 정한 문장이 없어 FE·BE가 각자 정했고, 그 어긋남이 모달을 통째로 접었다 — 그 사실이 이 주석과 SPEC §3.2.1의 존재 이유다.
 *
 * @param blockType 어느 블록의 판인가 — 질의값을 정규화해 그대로 되돌린다
 * @param current 지금 나가 있는 판. <strong>한 번도 안 나갔으면 {@code null}</strong>이다(US-6.2)
 * @param active 지금 유효한 판. <strong>{@code null}이 아니다</strong> — 그 뷰가 없으면 응답이 아니라 400이다
 */
public record ComparisonResult(String blockType, Side current, Side active) {

  /**
   * 한쪽 본문.
   *
   * @param version 판 번호
   * @param status 그 판의 상태
   * @param publishedAt 그 판이 나간 시각. <strong>왼쪽에서는 비지 않는다</strong>(게시 이력이 곧 왼쪽의 존재 조건이다). 오른쪽은 아직 안
   *     나간 판일 수 있어 {@code null}이 가능하다
   * @param payload 본문 전문 — 자바 타입으로 역직렬화하지 않는다. 미지 필드가 사라지면 «달라진 곳»이 실제와 다르게 보인다
   */
  public record Side(int version, String status, Instant publishedAt, JsonNode payload) {}
}
