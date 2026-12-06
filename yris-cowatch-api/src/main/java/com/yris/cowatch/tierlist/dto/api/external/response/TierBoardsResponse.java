package com.yris.cowatch.tierlist.dto.api.external.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;

/**
 * 티어표 목록 한 쪽.
 *
 * @param boards 티어표
 * @param nextCursor 다음 쪽 커서 — 끝이면 null
 */
public record TierBoardsResponse(List<Board> boards, String nextCursor) {

  /**
   * @param listId 카드를 가르는 번호 — 주소가 아니라 이 값으로는 들어갈 수 없다
   * @param boardId 티어표 — 비공개 티어표는 내 티어표 목록이 아니면 null이다(주소가 곧 초대장이다)
   * @param title 제목
   * @param isPrivate 목록에 주소를 내지 않는지
   * @param viewerCount 보는 사람 수
   * @param likeCount 좋아요 수
   * @param commentCount 댓글 수
   * @param lastActiveAt 마지막 이동 시각
   * @param createdAt 만든 시각
   * @param preview S·A·B 줄마다 앞 포스터(RDS 반영본 기준)
   */
  public record Board(
      long listId,
      String boardId,
      String title,
      @JsonProperty("isPrivate") boolean isPrivate,
      long viewerCount,
      int likeCount,
      int commentCount,
      Instant lastActiveAt,
      Instant createdAt,
      List<Preview> preview) {}

  /**
   * @param tier {@code S}·{@code A}·{@code B}
   * @param posterUrls 포스터 주소
   */
  public record Preview(String tier, List<String> posterUrls) {}
}
