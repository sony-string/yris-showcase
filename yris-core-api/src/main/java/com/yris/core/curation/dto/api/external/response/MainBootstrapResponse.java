package com.yris.core.curation.dto.api.external.response;

import java.util.List;

/**
 * 메인 부트스트랩 응답.
 *
 * <p>두 배열은 항상 존재한다 — 비로그인이어도 {@code recentlyViewedGuides}는 빈 배열로 나가고 필드가 사라지지 않는다. 그 구분이 무너지면 소비자가
 * 캐시에서 필드를 읽을 때 {@code undefined}를 만난다.
 */
public record MainBootstrapResponse(
    List<GuideSectionResponse> guideSections, List<RecentGuideResponse> recentlyViewedGuides) {}
