package com.yris.cowatch.schedule.dto.interdomain.result;

import java.util.UUID;

/**
 * 취소됐는데 디스코드 이벤트가 남은 편성 하나(SPEC-FDH-404).
 *
 * @param slotId 편성 ID
 * @param discordEventId 지울 디스코드 이벤트 ID
 */
public record DiscordCancelledSlotResult(UUID slotId, String discordEventId) {}
