package com.yris.core.curation.dto.interdomain.result;

import java.util.List;

/**
 * 메인 부트스트랩 한 응답분.
 *
 * <p>두 배열은 <strong>둘 다 항상 존재</strong>한다 — "비어 있음"과 "없음"의 구분이 곧 계약이다. 이어보기 조회가 실패해도 그 배열만 비우고 섹션 메타를
 * 인질로 잡지 않는다.
 *
 * @param guideSections 게시 섹션 메타. 서버가 정렬해 내리며 응답 배열 순서가 곧 렌더 순서다.
 * @param recentlyViewedGuides 이어보기. 비로그인·이력 0건이면 빈 배열이고 401이 아니다.
 */
public record MainBootstrapResult(
    List<GuideSectionResult> guideSections, List<RecentGuideResult> recentlyViewedGuides) {}
