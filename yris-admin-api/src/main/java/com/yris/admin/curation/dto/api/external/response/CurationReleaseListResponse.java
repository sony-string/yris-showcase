package com.yris.admin.curation.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 게시 구성 반영 이력 — 최근 20건·시간 역순.
 *
 * <p>게시 구성 패널 머리의 「마지막 반영 시각·행위자」도 이 목록의 첫 원소를 쓴다 — 별도 조회를 두지 않아 이력 영역이 실패하면 그 표시만 비고 나머지는 산다.
 *
 * @param items 반영 이벤트 — 시간 역순
 */
public record CurationReleaseListResponse(List<ReleaseEvent> items) {

  /**
   * 반영 한 번의 기록.
   *
   * <p>구성의 제목은 적용 시점 값을 굳힌 것이다 — 섹션이 개명·삭제된 뒤에도 그때 이름으로 읽히고, 「이 구성 불러오기」가 빠진 섹션을 이름으로 안내하는 재료가 된다.
   *
   * @param eventId 이벤트 식별자
   * @param appliedAt 반영 시각
   * @param actorName 반영한 어드민
   * @param composition 적용 후 게시 구성 — 순서대로
   */
  public record ReleaseEvent(
      long eventId, Instant appliedAt, String actorName, List<CompositionEntry> composition) {}

  /**
   * 그때 나간 섹션 하나.
   *
   * @param sectionId 섹션 식별자 — 「이 구성 불러오기」가 지목하는 값
   * @param titleKo 적용 시점 한국어 제목
   * @param displayOrder 그때 게시 순서
   */
  public record CompositionEntry(long sectionId, String titleKo, int displayOrder) {}
}
