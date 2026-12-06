package com.yris.admin.cowatchbot.dto.interdomain.result;

/**
 * 응답 {@code botServer} 칸(ARCH-FDH-307 §5 ①) — 봇 서버(감독)에 닿았는가.
 *
 * @param instanceId 감독 부팅 때 정한 id — 닿지 못했으면 null
 * @param startedAt 감독 부팅 시각, ISO 문자열 그대로 — 닿지 못했거나 명령 응답이면 null
 */
public record CowatchBotServerResult(boolean reachable, String instanceId, String startedAt) {

  /** 감독을 쓸 수 없음 — 두 칸 모두 null. */
  public static CowatchBotServerResult unreachable() {
    return new CowatchBotServerResult(false, null, null);
  }
}
