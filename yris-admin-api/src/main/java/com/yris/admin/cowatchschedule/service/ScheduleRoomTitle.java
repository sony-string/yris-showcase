package com.yris.admin.cowatchschedule.service;

import com.yris.admin.cowatchbot.service.CatalogTitle;
import com.yris.admin.cowatchbot.service.CowatchBotSettingsValidator;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Optional;

/**
 * 편성 봇 방 제목 — {@code [HH:mm 편성] {작품 한국어 제목} {회차 범위}}. 시각은 시작 시각의 KST 다.
 *
 * <p>회차 범위: 같은 시즌이면 {@code 1~2화}(한 화면 {@code 3화}), 시즌이 다르면 {@code 1기 12화~2기 3화}. 작품·회차를 읽지 못하면 그
 * 조각을 뺀다 — 설정 값 검사가 뒤에서 그 편성을 거절한다.
 *
 * <p>제목 상한은 방 만들기와 같은 코드 포인트 {@value CowatchBotSettingsValidator#TITLE_MAX_LENGTH}자다(admin-api 설정
 * 검사· cowatch-api {@code yris.room.title-max-length}). 넘치면 시각 머리와 회차 범위는 두고 작품 제목 끝을 {@value
 * #ELLIPSIS}로 줄인다.
 */
final class ScheduleRoomTitle {

  static final String ELLIPSIS = "…";

  private static final DateTimeFormatter KST_TIME =
      DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.of("Asia/Seoul"));

  private ScheduleRoomTitle() {}

  /**
   * @param catalog 작품 — 없거나 지웠으면 null
   */
  static String of(
      Instant startsAt,
      CatalogTitle catalog,
      long startCowatchEpisodeId,
      long endCowatchEpisodeId) {
    String prefix = "[" + KST_TIME.format(startsAt) + " 편성]";
    String range =
        catalog == null ? "" : rangeLabel(catalog, startCowatchEpisodeId, endCowatchEpisodeId);
    String name = catalog == null || catalog.titleKo() == null ? "" : catalog.titleKo().strip();
    int fixed = length(prefix) + (range.isEmpty() ? 0 : 1 + length(range));
    int room = CowatchBotSettingsValidator.TITLE_MAX_LENGTH - fixed - 1; // 작품 제목 앞 공백 한 칸
    if (!name.isEmpty() && length(name) > room) {
      name = room <= length(ELLIPSIS) ? "" : cut(name, room - length(ELLIPSIS)) + ELLIPSIS;
    }
    StringBuilder title = new StringBuilder(prefix);
    if (!name.isEmpty()) {
      title.append(' ').append(name);
    }
    if (!range.isEmpty()) {
      title.append(' ').append(range);
    }
    return title.toString();
  }

  /** 회차 범위 — 두 회차 중 하나라도 작품에 없으면 빈 문자열. */
  static String rangeLabel(
      CatalogTitle catalog, long startCowatchEpisodeId, long endCowatchEpisodeId) {
    Optional<CatalogTitle.CatalogEpisode> start = catalog.episode(startCowatchEpisodeId);
    Optional<CatalogTitle.CatalogEpisode> end = catalog.episode(endCowatchEpisodeId);
    if (start.isEmpty() || end.isEmpty()) {
      return "";
    }
    CatalogTitle.CatalogEpisode from = start.get();
    CatalogTitle.CatalogEpisode to = end.get();
    if (from.seasonNumber() != to.seasonNumber()) {
      return "%d기 %d화~%d기 %d화"
          .formatted(
              from.seasonNumber(), from.episodeNumber(), to.seasonNumber(), to.episodeNumber());
    }
    if (from.episodeNumber() == to.episodeNumber()) {
      return "%d화".formatted(from.episodeNumber());
    }
    return "%d~%d화".formatted(from.episodeNumber(), to.episodeNumber());
  }

  private static int length(String text) {
    return text.codePointCount(0, text.length());
  }

  /** 앞에서 코드 포인트 {@code count}자 — 잘린 끝의 공백은 걷는다. */
  private static String cut(String text, int count) {
    return text.substring(0, text.offsetByCodePoints(0, count)).stripTrailing();
  }
}
