package com.yris.admin.cowatchbot.dto.api.external.response;

import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * 봇요약(ARCH-FDH-307 §5 ①). {@link JsonNode} 칸은 감독 값 그대로다.
 *
 * @param playableCount 범위 안 넷플릭스 링크가 있는 회차 수
 */
public record CowatchBotSummaryResponse(
    UUID botId,
    Account account,
    Title title,
    Range range,
    int playableCount,
    String roomTitle,
    Run run) {

  /** 봇 계정 — 없거나 탈퇴면 닉네임·코드 null. */
  public record Account(UUID uid, String nickname, String nicknameCode) {}

  /** 작품 — 지운 작품이면 {@code titleKo} null. */
  public record Title(long cowatchTitleId, String titleKo) {}

  public record Range(Episode start, Episode end) {}

  /** 회차 — 작품 DB 에 없으면 번호·이름 null. */
  public record Episode(
      JsonNode cowatchEpisodeId, JsonNode seasonNumber, JsonNode episodeNumber, String titleKo) {}

  /** 실행 상태 — 감독 {@code BotRun} 그대로. */
  public record Run(
      String status,
      String endReason,
      JsonNode startedAt,
      JsonNode endedAt,
      JsonNode lastReportAt,
      JsonNode configVersion,
      JsonNode pendingConfigVersion,
      Progress progress) {}

  /** 운영 중 진행 — {@code RUNNING}이고 방이 있을 때만. */
  public record Progress(
      JsonNode roomId,
      JsonNode roomTitle,
      JsonNode roomOpenedAt,
      Episode episode,
      Episode nextEpisode,
      JsonNode positionMs,
      JsonNode episodeLengthMs,
      JsonNode viewerCount,
      JsonNode roundIndex,
      JsonNode roundTotal,
      String connection) {}
}
