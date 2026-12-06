package com.yris.core.guide.dto.interdomain.result;

import java.util.List;

/**
 * 회차 목록 — opened 시즌·회차만, 오름차순(SPEC-FDH-26-episode-dialog ED-d). 빈 목록이면 seasons가 빈 배열.
 *
 * <p>{@code publishedCeiling}은 게시 상한 튜플이고 <b>null일 수 있다</b> — 게시 이력이 없거나, 상한 조회가 실패했거나, 상한이 회차 축 밖일
 * 때다(SPEC-FDH-112-web §2.11). 셋 다 화면에서는 「준비 중」으로 같다.
 */
public record EpisodeListResult(
    List<SeasonEpisodesResult> seasons, EpisodePointResult publishedCeiling) {}
