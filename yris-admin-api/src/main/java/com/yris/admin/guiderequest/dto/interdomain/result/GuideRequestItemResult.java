package com.yris.admin.guiderequest.dto.interdomain.result;

import java.time.Instant;

/**
 * 작품 하나에 모인 가이드 요청.
 *
 * @param titleKo 한국어 제목. 없으면 {@code null}
 * @param coverAssetUrl 커버 절대 주소. 커버나 배포 도메인 설정이 없으면 {@code null}
 * @param guideStatus {@code preparing}·{@code published}
 */
public record GuideRequestItemResult(
    long animeId,
    String titleKo,
    String coverAssetUrl,
    String guideStatus,
    long totalCount,
    long memberCount,
    long visitorCount,
    Instant lastRequestedAt) {}
