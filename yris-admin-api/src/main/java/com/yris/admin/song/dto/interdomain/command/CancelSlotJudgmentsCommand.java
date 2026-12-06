package com.yris.admin.song.dto.interdomain.command;

/**
 * 그 자리(곡×플랫폼)의 미소화 판정 명령 <strong>전량</strong> 회수.
 *
 * <p>지목 단위가 명령이 아니라 자리인 것은 어드민이 요구하는 것이 「이 자리의 소화 대기를 푼다」이기 때문이다 — 하나만 취소하면 나머지가 남아 대기가 풀리지
 * 않는다(ARCH-FDH-141 §6 LD-3).
 *
 * @param animeId 대상 작품
 * @param songKey 자리의 곡 축
 * @param platform 자리의 플랫폼 축
 * @param actorName 취소자 — 인증 컨텍스트에서 온다
 */
public record CancelSlotJudgmentsCommand(
    long animeId, String songKey, String platform, String actorName) {}
