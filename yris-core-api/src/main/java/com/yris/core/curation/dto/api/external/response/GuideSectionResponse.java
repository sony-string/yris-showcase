package com.yris.core.curation.dto.api.external.response;

/**
 * 부트스트랩 섹션 메타 한 건의 와이어 형태.
 *
 * <p>싣지 <strong>않는</strong> 것이 이 계약의 절반이다: 내부 {@code id}(조회 키는 slug다) · <strong>게시 상태
 * 필드</strong>(섹션 축에는 그런 값이 아예 없다 — 게시는 {@code curation_published} 행의 존재이고, 응답에 도달한 섹션은 정의상 전부
 * 게시분이다) · {@code items}(카드는 섹션별 조회가 나른다) · 판별자·페이지네이션 필드.
 */
public record GuideSectionResponse(
    String slug, String title, String sectionSubtitle, int displayOrder, int itemCount) {}
