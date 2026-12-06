package com.yris.core.curation.repository;

/**
 * 부트스트랩 섹션 메타 한 행(요청 언어로 이미 해소된 상태).
 *
 * <p>{@code title}·{@code sectionSubtitle}은 조회 시점에 이미 언어 컬럼이 선택된 값이다 — 언어는 조인 조건이 아니라 SELECT 절의 컬럼
 * 선택이라(공통 번역 테이블) 이 지점 뒤로는 언어가 흐르지 않는다.
 *
 * <p>{@code sectionId}는 응답에 노출하지 않는 내부 PK다. 그럼에도 싣는 이유는 하나 — 게시 게이트 누수를 <strong>로그로 식별</strong>하기
 * 위해서다(지표 태그로는 쓰지 않는다).
 */
public interface GuideSectionRow {

  Long getSectionId();

  String getSlug();

  /** 요청 언어 컬럼이 비어 있으면 {@code null}이다 — 게시 게이트가 샜다는 신호이지 정상 값이 아니다. */
  String getTitle();

  /** 미저작·언어 결손 모두 {@code null}이며 <strong>둘 다 정상 값</strong>이다(헤더가 1줄로 줄어든다). */
  String getSectionSubtitle();

  Integer getDisplayOrder();

  /** 게시 작품만 센 카드 수. 실제 카드 수와 같은 화이트리스트로 세야 스켈레톤 예약이 어긋나지 않는다. */
  Integer getItemCount();
}
