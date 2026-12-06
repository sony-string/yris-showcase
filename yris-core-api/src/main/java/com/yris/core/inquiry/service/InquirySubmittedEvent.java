package com.yris.core.inquiry.service;

import java.time.Instant;

/**
 * 접수가 성립했다는 사실 — 알림은 이 사건을 커밋 뒤에 받아 나간다.
 *
 * <p>알림이 필요로 하는 값을 <b>사건에 담아</b> 보낸다: 알림은 응답 경로 밖에서 돌아 문의 행을 다시 읽을 수도 있지만, 그러면 읽는 시점에 따라 내용이 달라지고
 * 접수 당시의 모습이 아니게 된다.
 *
 * <p>이메일과 본문 전문은 담기지 않는다 — 알림이 그것을 실을 수 없으므로 애초에 사건에 넣지 않는다.
 *
 * @param report 가이드 오류 신고에서만 채워진다
 */
public record InquirySubmittedEvent(
    Long inquiryId,
    String categorySlug,
    String submitterType,
    String displayTitle,
    Instant submittedAt,
    Report report) {

  /**
   * 신고 대상 요약.
   *
   * @param animeTitleKo 작품 제목이 미저작이면 {@code null}
   */
  public record Report(
      String animeTitleKo,
      Integer seasonNumber,
      Integer episodeNumber,
      String blockType,
      String reportType) {}
}
