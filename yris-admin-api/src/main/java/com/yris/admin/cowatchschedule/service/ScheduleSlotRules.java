package com.yris.admin.cowatchschedule.service;

import com.yris.admin.cowatchschedule.dto.interdomain.result.CowatchScheduleSlotResult.Status;
import com.yris.admin.cowatchschedule.exception.CowatchScheduleException;
import com.yris.admin.cowatchschedule.service.ScheduleCatalogReader.ScheduleCatalog;
import com.yris.admin.cowatchschedule.service.ScheduleCatalogReader.ScheduleEpisode;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * 편성표 규칙(편성표 계약 v2 「규칙」) — 운영 편성 넣기의 시각·작품·회차 검사와 조회의 상태·방 ID 계산. 부르는 것이 없다(순수 함수).
 *
 * <p>DB 가 못 보는 규칙만 여기서 본다. 30분 단위는 DB 제약({@code ck_schedule_slot_half_hour})도 지키지만 먼저 보아 422 를 낸다.
 */
final class ScheduleSlotRules {

  /** 30분 단위 — UTC 에포크 초가 1,800의 배수(KST 오프셋이 시간 단위라 KST :00·:30과 같다). */
  static final long SLOT_STEP_SECONDS = 1800;

  /** 편성 길이 상한 — 범위 안 러닝타임 합(DB {@code ck_schedule_slot_time}도 3시간). */
  static final Duration MAX_DURATION = Duration.ofHours(3);

  private ScheduleSlotRules() {}

  /**
   * 시작 시각 — 30분 단위, 지금부터 {@code minLead}보다 넘게 남음(정확히 같으면 거절, 지난 시각 포함), 이번 주(KST) 안. 처음 어긴 것 하나를
   * 422 {@code cowatch-schedule-start-invalid}로 낸다.
   */
  static void checkStart(Instant startsAt, Instant now, Duration minLead) {
    if (startsAt.getNano() != 0
        || Math.floorMod(startsAt.getEpochSecond(), SLOT_STEP_SECONDS) != 0) {
      throw CowatchScheduleException.startInvalid("startsAt is not on a 30-minute boundary");
    }
    if (!startsAt.isAfter(now.plus(minLead))) {
      throw CowatchScheduleException.startInvalid(
          "startsAt must be more than %d minutes ahead".formatted(minLead.toMinutes()));
    }
    if (!ScheduleWeek.of(now).contains(startsAt)) {
      throw CowatchScheduleException.startInvalid("startsAt is not in this week");
    }
  }

  /**
   * 작품·회차 범위 — 작품이 없거나 비공개면 422 {@code cowatch-schedule-anime-unavailable}, 범위가 틀리면 422 {@code
   * cowatch-schedule-episode-invalid}.
   *
   * @param catalog 지우지 않은 작품과 회차 — 없으면 비어 있다
   * @return 범위의 양 끝과 러닝타임 합
   */
  static EpisodeRange range(
      Optional<ScheduleCatalog> catalog, long startCowatchEpisodeId, long endCowatchEpisodeId) {
    return range(catalog, startCowatchEpisodeId, endCowatchEpisodeId, Provider.NETFLIX);
  }

  /**
   * 고른 OTT로 보는 범위(SPEC-FDH-409-admin §3.6) — 범위 안 모든 회차에 그 OTT 링크가 있어야 하고, 길이는 그 OTT 규칙({@link
   * #runtimeSec(ScheduleEpisode, Provider)})으로 센다(SD-16).
   */
  static EpisodeRange range(
      Optional<ScheduleCatalog> catalog,
      long startCowatchEpisodeId,
      long endCowatchEpisodeId,
      Provider provider) {
    if (catalog.isEmpty() || !catalog.get().title().published()) {
      throw CowatchScheduleException.animeUnavailable();
    }
    List<ScheduleEpisode> episodes = catalog.get().episodes();
    int from = indexOf(episodes, startCowatchEpisodeId);
    int to = indexOf(episodes, endCowatchEpisodeId);
    if (from < 0 || to < 0) {
      throw CowatchScheduleException.episodeInvalid("episode is not in the title");
    }
    if (from > to) {
      throw CowatchScheduleException.episodeInvalid("start episode is after end episode");
    }
    long totalSec = 0;
    for (ScheduleEpisode episode : episodes.subList(from, to + 1)) {
      if (!episode.hasLink(provider)) {
        throw CowatchScheduleException.episodeInvalid(
            "episode has no %s link".formatted(provider.name().toLowerCase(Locale.ROOT)));
      }
      Integer runtime = runtimeSec(episode, provider);
      if (runtime == null) {
        throw CowatchScheduleException.episodeInvalid("episode runtime is unknown");
      }
      totalSec += runtime;
    }
    if (totalSec > MAX_DURATION.toSeconds()) {
      throw CowatchScheduleException.episodeInvalid("episode range is longer than 3 hours");
    }
    return new EpisodeRange(episodes.get(from), episodes.get(to), totalSec);
  }

  /**
   * 회차 러닝타임(초) — {@code runtime_sec}(0보다 크면), 없으면 {@code tmdb_runtime_min × 60}(0보다 크면), 둘 다 없으면
   * null.
   */
  static Integer runtimeSec(ScheduleEpisode episode, Provider provider) {
    Integer linkSec = episode.linkRuntimeSec(provider);
    if (linkSec != null && linkSec > 0) {
      return linkSec;
    }
    return runtimeSec(episode);
  }

  /**
   * 넷플릭스 회차 러닝타임(초) — TVING·쿠팡플레이는 {@link #runtimeSec(ScheduleEpisode, Provider)}가 링크 길이를 먼저 본다.
   */
  static Integer runtimeSec(ScheduleEpisode episode) {
    if (episode.runtimeSec() != null && episode.runtimeSec() > 0) {
      return episode.runtimeSec();
    }
    if (episode.tmdbRuntimeMin() != null && episode.tmdbRuntimeMin() > 0) {
      return episode.tmdbRuntimeMin() * 60;
    }
    return null;
  }

  /** 시각만으로 계산한 상태 — {@code now < opensAt} 예정, {@code < startsAt} 열림, {@code < endsAt} 진행, 그 밖 끝. */
  static Status status(Instant now, Instant opensAt, Instant startsAt, Instant endsAt) {
    if (now.isBefore(opensAt)) {
      return Status.SCHEDULED;
    }
    if (now.isBefore(startsAt)) {
      return Status.OPEN;
    }
    if (now.isBefore(endsAt)) {
      return Status.LIVE;
    }
    return Status.ENDED;
  }

  /** 어드민이 취소할 수 있나 — 운영 편성이고 이어진 방이 없고 {@code now < opensAt}(취소 마감 전). */
  static boolean deletable(ScheduleBoardSlot slot, Instant now, Instant opensAt) {
    return slot.scheduledBy() == null && slot.roomUid() == null && now.isBefore(opensAt);
  }

  /** 방 ID 표기 — {@code r_} + 하이픈 뺀 소문자 UUID(cowatch-api {@code RoomIds}와 같은 꼴). 없으면 null. */
  static String roomId(UUID roomUid) {
    return roomUid == null ? null : "r_" + roomUid.toString().replace("-", "");
  }

  private static int indexOf(List<ScheduleEpisode> episodes, long cowatchEpisodeId) {
    for (int i = 0; i < episodes.size(); i++) {
      if (episodes.get(i).cowatchEpisodeId() == cowatchEpisodeId) {
        return i;
      }
    }
    return -1;
  }

  /**
   * 검사를 지난 회차 범위.
   *
   * @param totalSec 범위 안 러닝타임 합(초) — 끝 시각 = 시작 + 이 값
   */
  record EpisodeRange(ScheduleEpisode start, ScheduleEpisode end, long totalSec) {}
}
