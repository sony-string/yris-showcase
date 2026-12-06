package com.yris.admin.blocklayout.dto.api.external.request;

import java.util.List;

/**
 * 반영 요청 본문 — <strong>그 층의 최종 구성</strong>이다.
 *
 * <p>편집본을 서버에 두지 않으므로 이 본문이 서버가 보는 유일한 구성이다. 부분 갱신이 아니라 전량 교체라, 여기 없는 블록은 「그대로 둔다」가 아니라 「내린다」는 뜻이다.
 *
 * <p><strong>검증 애노테이션을 붙이지 않는다</strong> — 프레임워크가 만든 4xx는 오류 카탈로그의 슬러그를 달지 못한다. {@code
 * displayOrder}가 {@code int}가 아니라 {@code Integer}인 것도 같은 결이다: 값이 빠진 것을 프레임워크가 0으로 메우면 「순서를 안 보냈다」와
 * 「0을 보냈다」가 구분되지 않는다.
 *
 * @param items 세울 블록 전량. 빈 배열은 「아무 블록도 세우지 않는다」이고 오류가 아니다. {@code null}은 오류다
 */
public record BlockLayoutPublishRequest(List<Item> items) {

  /**
   * 세울 블록 하나.
   *
   * @param blockType 표준 블록 10종의 계약 문자열
   * @param displayOrder 1부터 항목 수까지 빠짐없이 이어지는 자리 번호
   */
  public record Item(String blockType, Integer displayOrder) {}
}
