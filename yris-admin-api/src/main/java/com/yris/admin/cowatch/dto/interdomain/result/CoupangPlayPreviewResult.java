package com.yris.admin.cowatch.dto.interdomain.result;

import java.util.List;

/**
 * 쿠팡플레이 미리보기 — 쓰지 않는다(cowatch-extension#66, TVING {@link TvingPreviewResult}와 같은 꼴).
 *
 * @param titles 요청 순서
 * @param emptyEpisodeCount 미리보기 전, 쿠팡플레이 링크 행이 없고 TMDB에서 빠지지 않은 회차 수
 */
public record CoupangPlayPreviewResult(List<Title> titles, int emptyEpisodeCount) {

  public CoupangPlayPreviewResult {
    titles = List.copyOf(titles);
  }

  /**
   * @param title {@code collected.title}, 없으면 {@code 쿠팡플레이 <coupangPlayTitleId>} — 저장하지 않는다
   * @param startCowatchEpisodeId 실제로 쓴 시작 회차 — 시작 자리가 끝을 넘으면 null
   * @param pairs 이번에 새로 끼울 짝, 통산 순
   * @param leftoverCount 빈 회차가 없어 못 끼운 수
   * @param inUseSkipped 다른 같이보기 작품이 쓰는 코드 수
   */
  public record Title(
      String coupangPlayTitleId,
      String title,
      boolean titleMismatch,
      Long startCowatchEpisodeId,
      List<Pair> pairs,
      int leftoverCount,
      int inUseSkipped) {

    public Title {
      pairs = List.copyOf(pairs);
    }
  }

  public record Pair(long cowatchEpisodeId, String videoId) {}
}
