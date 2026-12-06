package com.yris.core.banner.dto.interdomain.result;

import java.util.List;

/**
 * 이벤트 목록.
 *
 * @param hasNew {@code items} 중 NEW가 켜진 카드가 하나라도 있으면 참 — 웹 헤더 「이벤트」 칸의 N 배지
 * @param items 사진 배너 카드를 목록 순서대로. 없으면 빈 목록.
 */
public record EventListResult(boolean hasNew, List<EventListItemResult> items) {}
