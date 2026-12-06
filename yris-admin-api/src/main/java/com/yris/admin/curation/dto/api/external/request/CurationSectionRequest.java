package com.yris.admin.curation.dto.api.external.request;

import java.util.List;

/**
 * 섹션 생성·저장 요청. {@code POST /v1/curations}와 {@code PUT /v1/curations/{sectionId}}가 <strong>같은
 * 본문</strong>을 받는다 — 편집 모델이 단층이라 요청이 곧 그 섹션의 전체 상태다(부분 갱신 없음).
 *
 * <p><strong>검증 애노테이션을 붙이지 않는다.</strong> 선검증은 service가 지고({@code CurationRequestValidator}), 여기 필드는
 * 전부 없을 수 있는 값으로 받는다 — {@code @Valid} 실패는 계약 슬러그 대신 Spring 기본 4xx로 나간다.
 *
 * <p><strong>항목 순서는 배열 순서다.</strong> 순서 값을 따로 받지 않고 서버가 배열 기준으로 재부여한다 — 순서 필드와 배열 순서가 어긋나는 제3의 상태를
 * 계약에서 없앤다.
 *
 * @param slug 조회·캐시 키. 게시 중에는 바꿀 수 없다
 * @param title 제목 — ko 필수·en 선택
 * @param subtitle 부제 — 두 언어 모두 선택
 * @param items 작품 구성 전량. 여기 없는 기존 항목은 물리 삭제된다
 */
public record CurationSectionRequest(
    String slug, LocalizedText title, LocalizedText subtitle, List<Item> items) {

  /**
   * 섹션에 담을 작품 하나.
   *
   * @param animeId 작품 식별자 — 실존 검증은 DB FK가 최종 방어다
   * @param recommendationReason 추천 이유 — 두 언어 모두 선택
   */
  public record Item(Long animeId, LocalizedText recommendationReason) {}

  /**
   * 저작 텍스트 한 벌. 공백만 든 값은 미저작(null)으로 접는다 — 번역 테이블의 not-blank CHECK와 같은 판단이다.
   *
   * @param ko 한국어 값
   * @param en 영문 값
   */
  public record LocalizedText(String ko, String en) {}
}
