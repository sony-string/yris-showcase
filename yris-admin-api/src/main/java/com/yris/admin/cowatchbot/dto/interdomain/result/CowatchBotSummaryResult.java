package com.yris.admin.cowatchbot.dto.interdomain.result;

import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * 봇요약 — 감독 {@code Bot} + 계정 닉네임({@code yris_core}) + 작품·회차 이름({@code yris_cowatch}) (ARCH-FDH-307
 * §5 ①).
 *
 * <p>{@link JsonNode} 칸은 감독이 준 값을 <strong>그대로</strong> 넘긴다(SPEC §3.7 「그대로」) — 모양 검사 밖의 칸이라 해석하지
 * 않는다. 없으면 JSON null 이다.
 *
 * @param playableCount 범위 안 넷플릭스 링크가 있는 회차 수 — 작품이 없으면 0
 * @param roomTitle 감독 {@code settings.roomTitle}
 */
public record CowatchBotSummaryResult(
    UUID botId,
    Account account,
    Title title,
    Range range,
    int playableCount,
    String roomTitle,
    Run run) {

  /**
   * 봇 계정.
   *
   * @param nickname 없거나 탈퇴면 null
   * @param nicknameCode 6자리 0 채움 — 없거나 탈퇴면 null
   */
  public record Account(UUID uid, String nickname, String nicknameCode) {}

  /**
   * 작품.
   *
   * @param titleKo 지운 작품이거나 읽기에 실패했으면 null
   */
  public record Title(long cowatchTitleId, String titleKo) {}

  /** 설정의 시작·끝 회차. */
  public record Range(Episode start, Episode end) {}

  /**
   * 회차 — 작품 DB 에 없으면(지운 작품 포함) 번호·이름이 null 이고 id 는 그대로다.
   *
   * @param cowatchEpisodeId 감독이 준 값(범위는 설정의 id)
   */
  public record Episode(
      JsonNode cowatchEpisodeId, JsonNode seasonNumber, JsonNode episodeNumber, String titleKo) {}

  /**
   * 감독 {@code BotRun}의 상태·사유·시각·버전 칸 그대로.
   *
   * @param progress {@code RUNNING}이고 방·회차가 있을 때만
   */
  public record Run(
      String status,
      String endReason,
      JsonNode startedAt,
      JsonNode endedAt,
      JsonNode lastReportAt,
      JsonNode configVersion,
      JsonNode pendingConfigVersion,
      Progress progress) {}

  /** 운영 중 진행 — 회차 둘에 {@code titleKo}를 붙이고 나머지는 감독 값 그대로. */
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
