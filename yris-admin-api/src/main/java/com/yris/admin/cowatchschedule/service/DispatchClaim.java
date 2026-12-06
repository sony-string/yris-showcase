package com.yris.admin.cowatchschedule.service;

import java.time.Instant;
import java.util.UUID;

/**
 * 편성 실행 차지 행 한 줄({@code yris_admin.cowatch_schedule_dispatch}).
 *
 * @param botId 이 편성의 봇 — 처음 만들기 전·실패면 null, 되살리는 동안은 지울 옛 봇
 * @param accountUid 이 차지가 고른 시스템 계정 — 감독이 그 계정을 거절했으면 null
 * @param instanceId 봇을 만든 감독 부팅 — 모르거나 다시 차지한 뒤면 null
 * @param attempt 차지 횟수(1부터)
 * @param updatedAt 마지막 차지·기록 시각
 * @param finishedAt 끝낸 시각 — 끝나지 않았으면 null
 */
public record DispatchClaim(
    UUID slotId,
    UUID botId,
    UUID accountUid,
    String instanceId,
    int attempt,
    Instant updatedAt,
    Instant finishedAt) {

  public boolean finished() {
    return finishedAt != null;
  }
}
