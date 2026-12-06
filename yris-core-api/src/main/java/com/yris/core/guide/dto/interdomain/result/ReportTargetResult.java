package com.yris.core.guide.dto.interdomain.result;

/**
 * 신고 대상 회차 — 작품과 회차가 <b>모두 공개</b>일 때만 만들어진다.
 *
 * @param animeTitleKo 알림 요약이 쓰는 한국어 제목. 미저작이면 {@code null}
 */
public record ReportTargetResult(Long episodeId, String animeTitleKo) {}
