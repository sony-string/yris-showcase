package com.yris.core.guide.dto.api.external.response;

/**
 * 회차 좌표 튜플 — {@code publishedCeiling}("여기까지 준비됨")의 와이어 형태.
 *
 * <p>저장값은 통산 N(ARCH-FDH-9 §4.4)이고 서버가 튜플로 변환해 내린다. 표시 정보일 뿐 준비 중 판정에 쓰지 않는다(판정 근거는 {@code blocks}
 * 자체 — ARCH §5.1).
 */
public record EpisodePointResponse(int seasonNumber, int episodeNumber) {}
