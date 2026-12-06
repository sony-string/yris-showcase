package com.yris.admin.curation.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 섹션 한 벌 — 저작 내용·게시 상태·작품 구성 전량.
 *
 * <p>생성 응답이 이 형태를 통째로 돌려준다(생성 규약 — 화면이 그 응답으로 편집기를 바로 연다). 목록에서도 같은 형태다 — 같은 물건을 두 형태로 두면 화면이 두 벌로
 * 그린다.
 *
 * @param sectionId 섹션 식별자
 * @param slug 조회·캐시 키
 * @param title 제목 — 객체는 항상 있고, ko는 항상 값·en은 미저작이면 null
 * @param subtitle 부제 — 객체는 항상 있고 미저작 언어가 null이다(화면 스키마가 객체를 필수로 받는다)
 * @param publishedOrder 게시 순서. null = 보관(미게시) — 게시 여부는 이 값 하나로 갈린다
 * @param updatedAt 마지막 저작 저장 시각 — 보관 정렬 축
 * @param items 작품 구성 — 순서대로
 */
public record CurationSectionResponse(
    long sectionId,
    String slug,
    LocalizedText title,
    LocalizedText subtitle,
    Integer publishedOrder,
    Instant updatedAt,
    List<CurationItemResponse> items) {

  /**
   * 저작 텍스트 한 벌 — 미저작 언어는 null이다.
   *
   * @param ko 한국어 값
   * @param en 영문 값
   */
  public record LocalizedText(String ko, String en) {}
}
