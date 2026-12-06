package com.yris.cowatch.schedule.dto.interdomain.result;

import com.yris.cowatch.common.catalog.OttProvider;
import java.time.Instant;
import java.util.UUID;

/**
 * 디스코드 이벤트를 만들 편성 하나(SPEC-FDH-404) — 작품·회차 번호는 부르는 쪽이 작품 조회로 푼다.
 *
 * @param slotId 편성 ID
 * @param startsAt 시작 시각
 * @param endsAt 끝 시각
 * @param cowatchTitleId 같이보기 작품
 * @param startCowatchEpisodeId 시작 회차
 * @param endCowatchEpisodeId 끝 회차
 * @param provider 편성 OTT(V28) — 이벤트 이름에 넣는다(SPEC-FDH-409-cowatch-api §3.12)
 */
public record DiscordSlotResult(
    UUID slotId,
    Instant startsAt,
    Instant endsAt,
    long cowatchTitleId,
    long startCowatchEpisodeId,
    long endCowatchEpisodeId,
    OttProvider provider) {}
