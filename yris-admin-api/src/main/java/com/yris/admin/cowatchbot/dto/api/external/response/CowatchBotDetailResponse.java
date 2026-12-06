package com.yris.admin.cowatchbot.dto.api.external.response;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import tools.jackson.databind.JsonNode;

/**
 * 상세 — 봇요약 칸(펼침) + {@code botServer}·설정·버전·만든/바꾼 시각과 어드민(ARCH-FDH-307 §5 ①). 명령 응답도 이 모양이다.
 *
 * @param summary 봇요약 칸 — JSON 에서는 이 객체의 칸이 바로 펼쳐진다
 */
public record CowatchBotDetailResponse(
    CowatchBotServerResponse botServer,
    @JsonUnwrapped CowatchBotSummaryResponse summary,
    Settings settings,
    long configVersion,
    JsonNode createdAt,
    JsonNode createdBy,
    JsonNode updatedAt,
    JsonNode updatedBy)
    implements CowatchBotDetailBody {

  /** 봇 설정(공통 조각). */
  public record Settings(
      long cowatchTitleId,
      long startCowatchEpisodeId,
      long endCowatchEpisodeId,
      String roomTitle,
      boolean reopenAfterFinal,
      long endTrimSec,
      WaitNotice waitNotice,
      String provider) {}

  public record WaitNotice(long leadSec, String nextEpisodeText, String finalEpisodeText) {}
}
