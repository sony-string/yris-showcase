package com.yris.admin.job.dto.api.external.response;

import java.util.List;

/**
 * 등록 작품 목록 — 전량을 한 응답으로 낸다.
 *
 * <p>페이징도 검색 파라미터도 없다. 규모가 수십 개이고 화면이 이 목록으로 선택·배지·프리필을 모두 그리므로, 거르기는 이미 받은 목록 위에서 화면이 한다.
 *
 * @param items 등록 이력이 있는 작품 전량. 0건이면 빈 배열이고 그것도 정상 응답이다
 */
public record RegisteredAnimeListResponse(List<RegisteredAnime> items) {

  /**
   * 작품 한 줄.
   *
   * <p>{@code isWithdrawn}의 이름에 {@code is}가 붙어 있는 것은 계약 문면 그대로다 — 필드 이름이 곧 클라이언트의 계약이라 관례에 맞춰 고치면
   * 화면이 깨진다.
   *
   * @param animeId 작품 식별자
   * @param displayTitle 표시명 — 서버 조립식의 결과이며 비어 있지 않다
   * @param isWithdrawn 철회 배지 재료
   * @param incompleteReasons 결손 사유. 비어 있지 않으면 화면이 실행을 잠그고 설정 화면으로 안내한다
   * @param hasActiveJob 참이면 실행 잠금
   * @param progressedThrough 만들어 둔 마지막 회차. {@code null}이면 실행 이력이 없다
   * @param requestedRange 누적 요청 구간. {@code null}이면 구간을 말한 요청 이력이 없다
   */
  public record RegisteredAnime(
      long animeId,
      String displayTitle,
      boolean isWithdrawn,
      List<String> incompleteReasons,
      boolean hasActiveJob,
      Integer progressedThrough,
      EpisodeRange requestedRange) {}

  /**
   * 회차 구간.
   *
   * @param start 시작 회차
   * @param end 끝 회차
   */
  public record EpisodeRange(int start, int end) {}
}
