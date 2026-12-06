package com.yris.admin.tierlist.dto.interdomain.result;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 채팅 신고 묶음 한 쪽.
 *
 * @param total 고른 상태의 신고가 있는 메시지 수
 * @param pendingTotal 상태와 관계없이 처리 대기 신고가 있는 메시지 수
 */
public record TierChatReportPageResult(List<Group> groups, long total, long pendingTotal) {

  public TierChatReportPageResult {
    groups = List.copyOf(groups);
  }

  /**
   * 메시지 하나의 묶음 — 신고 칸은 고른 상태의 신고만 센다. 보낸 사람은 이름 복사본뿐이다.
   *
   * @param boardId 티어표 공개 식별자
   * @param authorName 보낸 사람 이름 복사본 — 없으면 null
   * @param body 메시지 복사본
   * @param reasonCounts 사유 → 건수. 1건 이상인 사유만 있다
   * @param otherReasons 비지 않은 기타 사유 글, 최신순 최대 5개
   * @param resolution 마지막 처리 결과 — 처리 대기 묶음이면 null
   */
  public record Group(
      UUID messageId,
      String boardId,
      String boardTitle,
      String authorName,
      String body,
      Instant sentAt,
      long reportCount,
      Map<String, Long> reasonCounts,
      List<String> otherReasons,
      Instant lastReportedAt,
      String resolution) {}
}
