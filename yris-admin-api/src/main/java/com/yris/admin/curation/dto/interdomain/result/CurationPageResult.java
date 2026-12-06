package com.yris.admin.curation.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 페이지 모수 — 서버 정렬(게시 순 → 보관 최근 저장순)이 끝난 섹션 전량.
 *
 * @param sections 섹션 목록 — 받은 순서가 곧 표시 순서다
 */
public record CurationPageResult(List<Section> sections) {

  public CurationPageResult {
    sections = sections == null ? List.of() : List.copyOf(sections);
  }

  /**
   * 섹션 한 벌. 생성 결과도 이 형태를 그대로 쓴다(막 만든 섹션 = 항목대로·보관 상태).
   *
   * @param sectionId 섹션 식별자
   * @param slug 조회·캐시 키
   * @param titleKo 제목 한국어
   * @param titleEn 제목 영문 — 미저작이면 null
   * @param subtitleKo 부제 한국어 — 미저작이면 null
   * @param subtitleEn 부제 영문 — 미저작이면 null
   * @param publishedOrder 게시 순서 — 보관이면 null
   * @param updatedAt 마지막 저작 저장 시각
   * @param items 작품 구성 — 순서대로
   */
  public record Section(
      long sectionId,
      String slug,
      String titleKo,
      String titleEn,
      String subtitleKo,
      String subtitleEn,
      Integer publishedOrder,
      Instant updatedAt,
      List<Item> items) {

    public Section {
      items = items == null ? List.of() : List.copyOf(items);
    }
  }

  /**
   * 작품 항목 한 건 — 미리보기 카드 재료까지.
   *
   * @param animeId 작품 식별자
   * @param displayTitle 조립 끝난 표시명
   * @param coverUrl 완성 커버 URL — 키나 base가 없으면 null
   * @param genreCode 장르 코드 — 없으면 null
   * @param totalEpisodes 총 회차 — 없으면 null
   * @param opened 사용자 화면 공개 여부
   * @param displayOrder 섹션 안 순서(1부터)
   * @param reasonKo 추천 이유 한국어 — 미저작이면 null
   * @param reasonEn 추천 이유 영문 — 미저작이면 null
   */
  public record Item(
      long animeId,
      String displayTitle,
      String coverUrl,
      String genreCode,
      Integer totalEpisodes,
      boolean opened,
      int displayOrder,
      String reasonKo,
      String reasonEn) {}
}
