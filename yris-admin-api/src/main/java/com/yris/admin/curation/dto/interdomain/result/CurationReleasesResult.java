package com.yris.admin.curation.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 게시 구성 반영 이력 — 최근 상한 건·시간 역순.
 *
 * @param events 반영 이벤트 목록
 */
public record CurationReleasesResult(List<Event> events) {

  public CurationReleasesResult {
    events = events == null ? List.of() : List.copyOf(events);
  }

  /**
   * 반영 한 번.
   *
   * @param eventId 이벤트 식별자
   * @param appliedAt 반영 시각
   * @param actorName 반영한 어드민
   * @param composition 적용 후 구성 — 순서대로
   */
  public record Event(long eventId, Instant appliedAt, String actorName, List<Entry> composition) {

    public Event {
      composition = composition == null ? List.of() : List.copyOf(composition);
    }
  }

  /**
   * 그때 나간 섹션 하나 — 응답이 그리는 축만 든다(저장은 넓게, 응답은 좁게).
   *
   * @param sectionId 섹션 식별자 — 「이 구성 불러오기」 재료
   * @param titleKo 적용 시점 한국어 제목
   * @param displayOrder 그때 게시 순서
   */
  public record Entry(long sectionId, String titleKo, int displayOrder) {}
}
