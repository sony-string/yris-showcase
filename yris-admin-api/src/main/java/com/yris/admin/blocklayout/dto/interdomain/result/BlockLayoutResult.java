package com.yris.admin.blocklayout.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 한 층의 노출 구성 — 표준 블록 10종 뼈대에 그 층의 값과 생성 여부를 얹은 결과.
 *
 * <p>작품 층과 회차 층이 같은 형태를 쓴다. 두 층의 값이 같은 모양이고, 회차 층이 작품 층을 <strong>통째로 대신</strong>하므로 합성 결과를 담을 자리가
 * 필요 없기 때문이다. 상속 여부는 이 결과가 아니라 그것을 감싸는 {@link EpisodeBlockLayoutResult}가 든다.
 *
 * @param publishedAt 그 층의 마지막 반영 시각. 구성 행이 없으면 {@code null}이다
 * @param blocks 표준 블록 10종 전량. 길이가 항상 10이다
 */
public record BlockLayoutResult(Instant publishedAt, List<Block> blocks) {

  /**
   * 블록 한 줄.
   *
   * @param blockType 표준 블록 10종의 계약 문자열
   * @param generated 파이프라인이 이 블록을 만들었나
   * @param selected 지금 사용자에게 나가고 있나
   * @param displayOrder 나가고 있는 자리 번호. 고르지 않았으면 {@code null}이다
   */
  public record Block(
      String blockType, boolean generated, boolean selected, Integer displayOrder) {}
}
