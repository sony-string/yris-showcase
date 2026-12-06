package com.yris.admin.dashboard.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 작품 목록 한 페이지.
 *
 * <p>정렬은 조회가 이미 끝냈다 — 여기서 다시 손대면 서버가 두 곳에서 순서를 정하게 되고, 페이지를 넘길 때 행이 중복되거나 빠지는 형태로만 드러난다.
 *
 * @param items 이 페이지의 행
 * @param page 1부터 세는 현재 페이지 번호
 * @param size 한 페이지에 담기는 행 수
 * @param totalCount 전체 건수
 */
public record AnimeWorkspacePageResult(List<Row> items, int page, int size, long totalCount) {

  public AnimeWorkspacePageResult {
    items = items == null ? List.of() : List.copyOf(items);
  }

  /**
   * 작품 한 줄.
   *
   * @param animeId 작품 식별자
   * @param displayTitle 표시명 — 조립식이 폴백까지 처리하므로 비어 있지 않다
   * @param latestJobStatus 최근 잡 상태. {@code null}이면 실행 이력이 없다
   * @param jobCount 실행 이력 건수. 이력이 없으면 0이다
   * @param requestedRange 누적 요청 구간. {@code null}이면 구간을 말한 요청 이력이 없다
   * @param pendingReviewViewCount 이 작품의 검수 대기 뷰 수
   * @param withdrawn 철회 표시. 철회는 행 삭제가 아니므로 목록에 그대로 실린다
   * @param episodeSeasons 시즌별 회차 수(시즌 오름차순). 회차 축이 없는 작품은 빈 목록이다
   * @param lastReview 마지막 검수. {@code null}이면 사람이 일으킨 상태 전이가 없다
   */
  public record Row(
      long animeId,
      String displayTitle,
      String latestJobStatus,
      int jobCount,
      EpisodeRange requestedRange,
      long pendingReviewViewCount,
      boolean withdrawn,
      List<EpisodeSeason> episodeSeasons,
      LastReview lastReview) {

    public Row {
      episodeSeasons = episodeSeasons == null ? List.of() : List.copyOf(episodeSeasons);
    }
  }

  /** 회차 구간. 시작과 끝이 함께 서거나 함께 빈다. */
  public record EpisodeRange(int start, int end) {}

  /**
   * 한 시즌의 회차 수(SPEC-FDH-338 §1).
   *
   * @param season 시즌 번호. 회차 축의 시즌 열이 비어 있으면 {@code null}이다
   * @param registeredCount 회차 축에 있는 회차 수 — 수집 전 회차도 센다
   * @param generatedCount 회차별 요약 활성 판이 있는 회차 수
   * @param publishedCount 지금 게시 중인 판이 있는 회차 수
   * @param hiddenCount 숨긴 뒤 다시 게시하지 않은 뷰가 있는 회차 수
   */
  public record EpisodeSeason(
      Integer season,
      int registeredCount,
      int generatedCount,
      int publishedCount,
      int hiddenCount) {}

  /**
   * 마지막 검수 — 사람이 일으킨 가장 최근 상태 전이.
   *
   * @param actorName 전이 당시 기록된 어드민 이름
   * @param occurredAt 전이 시각
   */
  public record LastReview(String actorName, Instant occurredAt) {}
}
