package com.yris.admin.dashboard.dto.api.external.response;

import java.util.List;

/**
 * 검색 자동완성 응답.
 *
 * <p>대시보드와 큐레이션이 <strong>같은 엔드포인트</strong>를 쓴다. 그래서 대시보드가 그리지 않는 노출 여부가 행에 함께 실린다 — 큐레이션의 작품 추가 검색이
 * 그 값으로 미노출 배지를 그리고, 두 화면에 조회를 두 벌 두면 매칭 규칙이 갈린다. 커버 URL도 같은 이유로 실린다 — 큐레이션이 고른 작품의 포스터를 저장 전부터
 * 그린다.
 *
 * @param items 제안 작품. 0건이면 빈 배열이고 그것도 정상 응답이다
 */
public record AnimeSearchResponse(List<Item> items) {

  /**
   * 제안 한 줄.
   *
   * <p>{@code isOpened}의 이름도 계약 문면 그대로다.
   *
   * @param animeId 작품 식별자
   * @param displayTitle 표시명
   * @param isOpened 사용자 화면 공개 여부. 거짓이면 큐레이션이 「메인 미노출」 배지를 그린다
   * @param coverUrl 커버 완성 URL. 키나 base 설정이 없으면 {@code null}이고 화면은 대체 표지를 그린다
   */
  public record Item(long animeId, String displayTitle, boolean isOpened, String coverUrl) {}
}
