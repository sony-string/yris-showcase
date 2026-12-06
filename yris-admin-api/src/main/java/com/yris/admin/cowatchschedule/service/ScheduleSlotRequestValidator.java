package com.yris.admin.cowatchschedule.service;

import com.yris.admin.cowatchschedule.exception.CowatchScheduleException;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import tools.jackson.databind.JsonNode;

/**
 * 운영 편성 넣기 본문 형식 검사 — 400 {@code invalid-request}. JSON 타입을 그대로 본다: 문자열 {@code "3"}을 숫자로 받아 주지 않고
 * 소수도 받지 않는다.
 *
 * <p>칸을 {@code cowatchTitleId} → {@code episodeRange.startCowatchEpisodeId} → {@code
 * episodeRange.endCowatchEpisodeId} → {@code startsAt} → {@code provider} 순으로 보고 처음 어긴 칸을 {@code
 * detail} {@code <칸> is invalid}로 낸다(값은 싣지 않는다). 모르는 칸은 무시한다. {@code startsAt}은 오프셋이 붙은
 * ISO-8601({@code Z}·{@code +09:00})만 받는다. 이 검사는 DB 를 읽지 않는다 — 시각·작품·회차 규칙(422)은 그 뒤 몫이다.
 */
final class ScheduleSlotRequestValidator {

  private ScheduleSlotRequestValidator() {}

  static SlotRequest create(JsonNode body) {
    JsonNode node = body != null && body.isObject() ? body : null;
    long cowatchTitleId = positiveLong(field(node, "cowatchTitleId"), "cowatchTitleId");
    JsonNode range = field(node, "episodeRange");
    if (range == null || !range.isObject()) {
      throw CowatchScheduleException.invalidRequest("episodeRange");
    }
    long start =
        positiveLong(range.get("startCowatchEpisodeId"), "episodeRange.startCowatchEpisodeId");
    long end = positiveLong(range.get("endCowatchEpisodeId"), "episodeRange.endCowatchEpisodeId");
    Instant startsAt = instant(field(node, "startsAt"));
    return new SlotRequest(cowatchTitleId, start, end, startsAt, provider(field(node, "provider")));
  }

  /**
   * {@code provider} — 없거나 null이면 {@code NETFLIX}, 그 밖은 {@code "NETFLIX"}·{@code "TVING"}·{@code
   * "COUPANG_PLAY"}만(SPEC-FDH-409-admin §3.6).
   */
  private static Provider provider(JsonNode node) {
    if (node == null || node.isNull()) {
      return Provider.NETFLIX;
    }
    if (node.isString()) {
      for (Provider provider : Provider.values()) {
        if (provider.name().equals(node.asString())) {
          return provider;
        }
      }
    }
    throw CowatchScheduleException.invalidRequest("provider");
  }

  private static JsonNode field(JsonNode body, String name) {
    return body == null ? null : body.get(name);
  }

  /** JSON 정수이고 1 이상 {@code long}. */
  private static long positiveLong(JsonNode node, String name) {
    if (node == null || !node.isIntegralNumber() || !node.canConvertToLong()) {
      throw CowatchScheduleException.invalidRequest(name);
    }
    long value = node.asLong();
    if (value < 1) {
      throw CowatchScheduleException.invalidRequest(name);
    }
    return value;
  }

  /** 오프셋이 붙은 ISO-8601 시각 문자열. */
  private static Instant instant(JsonNode node) {
    if (node == null || !node.isString()) {
      throw CowatchScheduleException.invalidRequest("startsAt");
    }
    try {
      return OffsetDateTime.parse(node.asString(), DateTimeFormatter.ISO_OFFSET_DATE_TIME)
          .toInstant();
    } catch (DateTimeParseException exception) {
      throw CowatchScheduleException.invalidRequest("startsAt");
    }
  }

  /** 형식을 지킨 넣기 본문. */
  record SlotRequest(
      long cowatchTitleId,
      long startCowatchEpisodeId,
      long endCowatchEpisodeId,
      Instant startsAt,
      Provider provider) {}
}
