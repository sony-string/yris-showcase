package com.yris.admin.tierlist.dto.interdomain.result;

import java.time.Instant;

/**
 * 작품 풀 항목 하나 — 목록·추가·고치기가 같은 모양을 낸다.
 *
 * @param posterUrl 배포 도메인을 붙인 포스터 주소. 키나 도메인 설정이 없으면 null
 * @param animeTitle 참조한 가이드 작품의 표시 제목(한국어 → 영어 → 작품 번호). 참조가 없거나 작품이 지워졌으면 null
 * @param status {@code ACTIVE}·{@code ARCHIVED}
 * @param firstAiredYear 첫 방영 연도 — 없으면 null
 * @param firstAiredQuarter 첫 방영 분기(1~4) — 없으면 null
 * @param popularity 인기도(0 이상) — 없으면 null
 */
public record TierItemResult(
    long id,
    String title,
    String posterUrl,
    Long animeId,
    String animeTitle,
    String status,
    int sortOrder,
    Instant createdAt,
    Integer firstAiredYear,
    Integer firstAiredQuarter,
    Integer popularity) {}
