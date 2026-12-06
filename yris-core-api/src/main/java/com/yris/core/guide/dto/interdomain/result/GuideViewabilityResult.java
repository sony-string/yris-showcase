package com.yris.core.guide.dto.interdomain.result;

import java.util.Map;

/**
 * 작품별 가이드 열람 가능 여부 — 게시 상한 회차 이내에 공개된 회차가 하나라도 있으면 {@code true}, 없으면 {@code false}다.
 *
 * <p><b>맵에 없는 작품은 판정하지 못한 것이다.</b> 「없음」이 아니다 — 호출부가 그 둘을 합치면 저장소 장애가 「가이드 준비 중」으로 둔갑해 진입을
 * 막는다(ARCH-FDH-27 LD-12).
 */
public record GuideViewabilityResult(Map<Long, Boolean> viewableByAnimeId) {}
