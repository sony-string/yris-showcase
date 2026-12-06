package com.yris.admin.curation.dto.interdomain.command;

import java.util.List;

/**
 * 섹션 생성. 필드 전부 검증 전 원문이다 — 선검증은 service가 진다.
 *
 * @param slug 조회·캐시 키
 * @param titleKo 제목 한국어 — 계약상 필수
 * @param titleEn 제목 영문 — 선택
 * @param subtitleKo 부제 한국어 — 선택
 * @param subtitleEn 부제 영문 — 선택
 * @param items 작품 구성 전량 — 배열 순서가 곧 항목 순서
 * @param actorName 생성자 — 세션에서 온다
 */
public record CreateSectionCommand(
    String slug,
    String titleKo,
    String titleEn,
    String subtitleKo,
    String subtitleEn,
    List<ItemInput> items,
    String actorName) {

  public CreateSectionCommand {
    items = items == null ? List.of() : List.copyOf(items);
  }

  /**
   * 담을 작품 하나.
   *
   * @param animeId 작품 식별자
   * @param reasonKo 추천 이유 한국어 — 선택
   * @param reasonEn 추천 이유 영문 — 선택
   */
  public record ItemInput(Long animeId, String reasonKo, String reasonEn) {}
}
