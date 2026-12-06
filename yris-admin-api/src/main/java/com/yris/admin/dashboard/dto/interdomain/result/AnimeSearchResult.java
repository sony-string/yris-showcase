package com.yris.admin.dashboard.dto.interdomain.result;

import java.util.List;

/**
 * 검색 제안 목록.
 *
 * <p>매치된 축이나 매치 문자열을 싣지 않는다. 어드민은 찾으려는 작품을 이미 알고 있어 «왜 걸렸는지»가 선택을 바꾸지 않고, 필요해지면 가산 필드로 더할 수 있다.
 *
 * <p>0건도 정상이다 — 화면이 그 빈 목록으로 «검색 결과 없음»을 그린다.
 *
 * @param items 제안 작품. 상한까지만 담긴다
 */
public record AnimeSearchResult(List<Item> items) {

  public AnimeSearchResult {
    items = items == null ? List.of() : List.copyOf(items);
  }

  /**
   * 제안 한 줄.
   *
   * @param animeId 작품 식별자 — 선택하면 이 값으로 작품 화면에 들어간다
   * @param displayTitle 표시명
   * @param opened 사용자 화면에 공개돼 있는가. 큐레이션 화면이 이 값으로 미노출 배지를 그린다
   * @param coverUrl 커버 완성 URL — 큐레이션 화면이 추가하는 순간 포스터를 그린다. 키나 base 설정이 없으면 {@code null}
   */
  public record Item(long animeId, String displayTitle, boolean opened, String coverUrl) {}
}
