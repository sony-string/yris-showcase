package com.yris.admin.cowatchbot.dto.interdomain.result;

import tools.jackson.databind.JsonNode;

/**
 * 상세 — 봇요약 + 감독 {@code Bot}의 설정·버전·만든/바꾼 시각과 어드민(ARCH-FDH-307 §5 ①).
 *
 * @param summary 감독을 쓸 수 없으면 null(그때 응답은 {@code botServer} 하나)
 * @param settings 감독 {@code settings} — 형식만 본 값
 */
public record CowatchBotDetailResult(
    CowatchBotServerResult botServer,
    CowatchBotSummaryResult summary,
    Settings settings,
    long configVersion,
    JsonNode createdAt,
    JsonNode createdBy,
    JsonNode updatedAt,
    JsonNode updatedBy) {

  /** 감독을 쓸 수 없음 — {@code botServer} 하나. */
  public static CowatchBotDetailResult unreachable() {
    return new CowatchBotDetailResult(
        CowatchBotServerResult.unreachable(), null, null, 0, null, null, null, null);
  }

  /** 봇 설정(ARCH §5 ① 공통 조각). */
  public record Settings(
      long cowatchTitleId,
      long startCowatchEpisodeId,
      long endCowatchEpisodeId,
      String roomTitle,
      boolean reopenAfterFinal,
      long endTrimSec,
      WaitNotice waitNotice,
      String provider) {}

  /** 대기 안내 채팅. */
  public record WaitNotice(long leadSec, String nextEpisodeText, String finalEpisodeText) {}
}
