package com.yris.admin.dashboard.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 작품 목록 한 행.
 *
 * <p>{@code isWithdrawn}의 이름에 {@code is}가 붙어 있는 것은 계약 문면 그대로다 — 필드 이름이 곧 클라이언트의 계약이라 자바 관례에 맞춰 고치면
 * 화면이 깨진다.
 *
 * <p>최근 잡 상태를 닫힌 타입이 아니라 문자열로 나른다. 상태 어휘의 소유자는 파이프라인이고, 값이 하나 늘어나는 순간 어드민이 정상 데이터를 읽다가 터지는 쪽으로 실패한다
 * — 배지 매핑은 화면이 한다.
 *
 * @param animeId 작품 식별자
 * @param displayTitle 표시명 — 서버 조립식의 결과이며 비어 있지 않다
 * @param latestJobStatus 최근 잡 상태. {@code null}이면 실행 이력이 없다
 * @param jobCount 실행 이력 건수
 * @param requestedRange 누적 요청 구간 — 등록값이 아니라 발주 이력의 합성이다. {@code null}이면 구간을 말한 이력이 없다
 * @param pendingReviewViewCount 이 작품의 검수 대기 뷰 수
 * @param isWithdrawn 철회 배지 재료
 * @param episodeSeasons 시즌별 회차 수(시즌 오름차순). 빈 배열이면 회차 축이 없다
 * @param lastReview 마지막 검수. {@code null}이면 사람이 일으킨 상태 전이가 없다
 */
public record AnimeWorkspaceRowResponse(
    long animeId,
    String displayTitle,
    String latestJobStatus,
    int jobCount,
    EpisodeRange requestedRange,
    long pendingReviewViewCount,
    boolean isWithdrawn,
    List<EpisodeSeason> episodeSeasons,
    LastReview lastReview) {

  /**
   * 회차 구간.
   *
   * @param start 시작 회차
   * @param end 끝 회차
   */
  public record EpisodeRange(int start, int end) {}

  /**
   * 한 시즌의 회차 수.
   *
   * @param season 시즌 번호. 비어 있을 수 있다
   * @param registeredCount 등록 회차 수
   * @param generatedCount 생성 회차 수
   * @param publishedCount 게시 회차 수
   * @param hiddenCount 숨김 회차 수
   */
  public record EpisodeSeason(
      Integer season,
      int registeredCount,
      int generatedCount,
      int publishedCount,
      int hiddenCount) {}

  /**
   * 마지막 검수.
   *
   * @param actorName 어드민 이름
   * @param occurredAt 전이 시각
   */
  public record LastReview(String actorName, Instant occurredAt) {}
}
