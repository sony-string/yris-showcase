package com.yris.admin.publish.dto.api.external.response;

import java.time.Instant;

/**
 * 메타 게시 결과 — 시각 하나와 증가분 셋.
 *
 * @param metaPublishedAt 이번 실행으로 찍힌 시각. 증가분이 0이어도 갱신된다
 * @param addedSeasonCount 새로 세운 시즌 수
 * @param addedEpisodeCount 새로 세운 회차 수
 * @param addedTranslationCount 새로 세운 번역 행 수
 */
public record MetaPublishResponse(
    Instant metaPublishedAt,
    int addedSeasonCount,
    int addedEpisodeCount,
    int addedTranslationCount) {}
