package com.yris.core.banner.dto.interdomain.result;

import java.util.List;

/**
 * 메인 배너 한 칸.
 *
 * @param spotlightOn 켜져 있으면 웹이 배너 대신 기존 같이보기 섹션을 그린다. 그래도 {@code items}는 그대로 싣는다.
 * @param items 게시 중 배너를 칸 순서대로. 없으면 빈 목록.
 */
public record MainBannerResult(boolean spotlightOn, List<MainBannerItemResult> items) {}
