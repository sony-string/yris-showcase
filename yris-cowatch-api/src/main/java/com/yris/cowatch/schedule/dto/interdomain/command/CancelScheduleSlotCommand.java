package com.yris.cowatch.schedule.dto.interdomain.command;

import com.yris.cowatch.common.usage.UsageContext;
import java.util.UUID;

/**
 * 회원이 자기 편성을 취소한다.
 *
 * @param userId 취소하는 회원
 * @param slotId 경로의 편성 ID 그대로 — UUID 꼴이 아니면 서비스가 없는 편성으로 답한다
 * @param usage 요청의 기록 문맥 — 시스템 계정 토큰인지를 여기서 본다
 */
public record CancelScheduleSlotCommand(UUID userId, String slotId, UsageContext usage) {}
