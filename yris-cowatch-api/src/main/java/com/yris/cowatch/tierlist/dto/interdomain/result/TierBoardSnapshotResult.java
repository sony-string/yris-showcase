package com.yris.cowatch.tierlist.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 티어표 스냅샷.
 *
 * @param boardId 티어표
 * @param title 제목
 * @param isMine 요청 방문자 번호가 주인인지
 * @param isPrivate 목록에 주소를 내지 않는지
 * @param isLocked 주인까지 모두의 이동을 막았는지
 * @param likeCount 좋아요 수
 * @param liked 요청 방문자 번호가 좋아요를 눌렀는지
 * @param commentCount 댓글 수
 * @param viewerCount 보는 사람 수
 * @param createdAt 만든 시각
 * @param epoch 실시간 상태를 올린 회차
 * @param seq 마지막 이동 번호
 * @param items ACTIVE 작품(작품 풀 순서) + S~D에 놓인 ARCHIVED 작품
 * @param placements S~D 배치
 */
public record TierBoardSnapshotResult(
    String boardId,
    String title,
    boolean isMine,
    boolean isPrivate,
    boolean isLocked,
    int likeCount,
    boolean liked,
    int commentCount,
    long viewerCount,
    Instant createdAt,
    String epoch,
    long seq,
    List<Item> items,
    List<Placement> placements) {

  /**
   * @param id 작품
   * @param title 제목
   * @param posterUrl 포스터 절대 주소 — 없으면 null
   * @param animeId 어드민이 이은 가이드 작품 — 없으면 null(홍보 띠만 쓴다)
   * @param archived 보관 작품인지
   * @param firstAiredYear 첫 방영 연도 — 없으면 null
   * @param firstAiredQuarter 첫 방영 분기(1~4) — 없으면 null
   * @param popularity 인기도(0 이상) — 없으면 null
   */
  public record Item(
      long id,
      String title,
      String posterUrl,
      Long animeId,
      boolean archived,
      Integer firstAiredYear,
      Integer firstAiredQuarter,
      Integer popularity) {}

  /**
   * @param itemId 작품
   * @param tier {@code S}~{@code D}
   * @param key 정렬 키
   * @param seq 이 배치를 쓴 이동 번호
   */
  public record Placement(long itemId, String tier, String key, long seq) {}
}
