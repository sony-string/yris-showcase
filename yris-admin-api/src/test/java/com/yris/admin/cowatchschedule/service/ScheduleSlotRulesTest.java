package com.yris.admin.cowatchschedule.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatchschedule.dto.interdomain.result.CowatchScheduleSlotResult.Status;
import com.yris.admin.cowatchschedule.exception.CowatchScheduleException;
import com.yris.admin.cowatchschedule.service.ScheduleCatalogReader.ScheduleCatalog;
import com.yris.admin.cowatchschedule.service.ScheduleCatalogReader.ScheduleEpisode;
import com.yris.admin.cowatchschedule.service.ScheduleCatalogReader.ScheduleTitle;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** 편성표 규칙 — 시작 시각(30분 단위·5분 마감·이번 주)·작품·회차 범위·상태·취소 가능·방 ID. */
class ScheduleSlotRulesTest {

  private static final Duration MIN_LEAD = Duration.ofMinutes(5);

  /** 2026-10-28(수) 20:00 KST. 이번 주는 10-26(월) 00:00 ~ 11-02(월) 00:00 KST. */
  private static final Instant NOW = Instant.parse("2026-10-28T11:00:00Z");

  private static void assertRejected(ThrowingCallable call, ErrorCode code) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            CowatchScheduleException.class, e -> assertThat(e.getErrorCode()).isEqualTo(code));
  }

  @Nested
  @DisplayName("시작 시각 — 422 cowatch-schedule-start-invalid")
  class Start {

    private void assertInvalid(Instant startsAt, Instant now) {
      assertRejected(
          () -> ScheduleSlotRules.checkStart(startsAt, now, MIN_LEAD),
          ErrorCode.COWATCH_SCHEDULE_START_INVALID);
    }

    @Test
    @DisplayName("30분 단위가 아니면(:15·:00:01·나노초) 거절, :00·:30 은 받는다")
    void halfHourBoundary() {
      assertInvalid(Instant.parse("2026-10-28T12:15:00Z"), NOW);
      assertInvalid(Instant.parse("2026-10-28T12:00:01Z"), NOW);
      assertInvalid(Instant.parse("2026-10-28T12:00:00.001Z"), NOW);
      assertThatCode(
              () ->
                  ScheduleSlotRules.checkStart(
                      Instant.parse("2026-10-28T12:30:00Z"), NOW, MIN_LEAD))
          .doesNotThrowAnyException();
      assertThatCode(
              () ->
                  ScheduleSlotRules.checkStart(
                      Instant.parse("2026-10-28T12:00:00Z"), NOW, MIN_LEAD))
          .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("정확히 5분 남으면 거절, 5분 1초면 받는다 — 지난 시각·지금도 거절")
    void minLead() {
      Instant startsAt = Instant.parse("2026-10-28T11:30:00Z");

      assertInvalid(startsAt, startsAt.minus(MIN_LEAD));
      assertThatCode(
              () ->
                  ScheduleSlotRules.checkStart(
                      startsAt, startsAt.minus(MIN_LEAD).minusSeconds(1), MIN_LEAD))
          .doesNotThrowAnyException();
      assertInvalid(startsAt, startsAt);
      assertInvalid(Instant.parse("2026-10-28T10:30:00Z"), NOW);
    }

    @Test
    @DisplayName("이번 주 밖(다음 주 월 00:00 KST 부터)은 거절, 일 23:30 KST 는 받는다")
    void thisWeekOnly() {
      Instant nextMonday = Instant.parse("2026-11-01T15:00:00Z");

      assertInvalid(nextMonday, NOW);
      assertInvalid(nextMonday.plus(Duration.ofDays(1)), NOW);
      assertThatCode(
              () ->
                  ScheduleSlotRules.checkStart(
                      nextMonday.minus(Duration.ofMinutes(30)), NOW, MIN_LEAD))
          .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("주 경계 — 일 23:50 KST 에는 월 00:00 KST(다음 주) 편성을 넣지 못한다, 월 00:00 이 되면 그 주가 이번 주")
    void weekEdgeAtSundayNight() {
      Instant monday = Instant.parse("2026-11-01T15:00:00Z");
      Instant sundayNight = monday.minus(Duration.ofMinutes(10));

      assertInvalid(monday.plus(Duration.ofMinutes(30)), sundayNight);
      assertThatCode(
              () ->
                  ScheduleSlotRules.checkStart(
                      monday.plus(Duration.ofMinutes(30)), monday, MIN_LEAD))
          .doesNotThrowAnyException();
    }
  }

  @Nested
  @DisplayName("작품·회차 범위")
  class Range {

    private static final long TITLE = 3;

    /** S1E1~S1E4 (1·2·3·4화, 각 1,440초, 링크 있음) + S2E1 (5). */
    private static List<ScheduleEpisode> episodes() {
      List<ScheduleEpisode> episodes = new ArrayList<>();
      for (int number = 1; number <= 4; number++) {
        episodes.add(new ScheduleEpisode(number, TITLE, 1, number, 80_000L + number, 1440, null));
      }
      episodes.add(new ScheduleEpisode(5, TITLE, 2, 1, 80_005L, 1440, null));
      return episodes;
    }

    private static Optional<ScheduleCatalog> catalog(List<ScheduleEpisode> episodes) {
      return Optional.of(
          new ScheduleCatalog(new ScheduleTitle(TITLE, "진격의 거인", true, null), episodes));
    }

    @Test
    @DisplayName("범위의 양 끝과 러닝타임 합 — 시즌을 넘어도 (시즌, 화) 순")
    void sumsRuntime() {
      ScheduleSlotRules.EpisodeRange range = ScheduleSlotRules.range(catalog(episodes()), 3, 5);

      assertThat(range.start().cowatchEpisodeId()).isEqualTo(3);
      assertThat(range.end().cowatchEpisodeId()).isEqualTo(5);
      assertThat(range.totalSec()).isEqualTo(3 * 1440);
    }

    @Test
    @DisplayName("작품이 없거나(지움 포함) 비공개면 422 anime-unavailable")
    void animeUnavailable() {
      assertRejected(
          () -> ScheduleSlotRules.range(Optional.empty(), 1, 1),
          ErrorCode.COWATCH_SCHEDULE_ANIME_UNAVAILABLE);
      Optional<ScheduleCatalog> unpublished =
          Optional.of(
              new ScheduleCatalog(new ScheduleTitle(TITLE, "하이큐!!", false, null), episodes()));
      assertRejected(
          () -> ScheduleSlotRules.range(unpublished, 1, 1),
          ErrorCode.COWATCH_SCHEDULE_ANIME_UNAVAILABLE);
    }

    @Test
    @DisplayName("작품 밖 회차·역순은 422 episode-invalid, 한 화(시작 = 끝)는 받는다")
    void outsideOrReversed() {
      assertRejected(
          () -> ScheduleSlotRules.range(catalog(episodes()), 1, 99),
          ErrorCode.COWATCH_SCHEDULE_EPISODE_INVALID);
      assertRejected(
          () -> ScheduleSlotRules.range(catalog(episodes()), 5, 4),
          ErrorCode.COWATCH_SCHEDULE_EPISODE_INVALID);
      assertThat(ScheduleSlotRules.range(catalog(episodes()), 2, 2).totalSec()).isEqualTo(1440);
    }

    @Test
    @DisplayName("범위 안 회차 하나라도 넷플릭스 링크가 없으면 422 — 범위 밖 회차는 보지 않는다")
    void netflixLink() {
      List<ScheduleEpisode> episodes = episodes();
      episodes.set(2, new ScheduleEpisode(3, TITLE, 1, 3, null, 1440, null));

      assertRejected(
          () -> ScheduleSlotRules.range(catalog(episodes), 2, 4),
          ErrorCode.COWATCH_SCHEDULE_EPISODE_INVALID);
      assertThat(ScheduleSlotRules.range(catalog(episodes), 4, 5).totalSec()).isEqualTo(2880);
    }

    @Test
    @DisplayName("러닝타임 — runtime_sec(>0), 없으면 tmdb_runtime_min × 60(>0), 둘 다 없거나 0 이면 422")
    void runtimeFallback() {
      List<ScheduleEpisode> episodes = episodes();
      episodes.set(0, new ScheduleEpisode(1, TITLE, 1, 1, 80_001L, null, 24));
      episodes.set(1, new ScheduleEpisode(2, TITLE, 1, 2, 80_002L, 0, 25));
      episodes.set(2, new ScheduleEpisode(3, TITLE, 1, 3, 80_003L, null, 0));

      assertThat(ScheduleSlotRules.range(catalog(episodes), 1, 2).totalSec())
          .isEqualTo(24 * 60 + 25 * 60);
      assertRejected(
          () -> ScheduleSlotRules.range(catalog(episodes), 1, 3),
          ErrorCode.COWATCH_SCHEDULE_EPISODE_INVALID);
    }

    @Test
    @DisplayName("합이 정확히 3시간(10,800초)이면 받고, 1초라도 넘으면 422")
    void maxDuration() {
      List<ScheduleEpisode> exact =
          List.of(
              new ScheduleEpisode(1, TITLE, 1, 1, 1L, 5400, null),
              new ScheduleEpisode(2, TITLE, 1, 2, 2L, 5400, null));
      List<ScheduleEpisode> over =
          List.of(
              new ScheduleEpisode(1, TITLE, 1, 1, 1L, 5400, null),
              new ScheduleEpisode(2, TITLE, 1, 2, 2L, 5401, null));

      assertThat(ScheduleSlotRules.range(catalog(exact), 1, 2).totalSec()).isEqualTo(10_800);
      assertRejected(
          () -> ScheduleSlotRules.range(catalog(over), 1, 2),
          ErrorCode.COWATCH_SCHEDULE_EPISODE_INVALID);
    }
  }

  @Nested
  @DisplayName("상태·취소 가능·방 ID")
  class Board {

    private static final Instant STARTS = Instant.parse("2026-10-28T12:00:00Z");
    private static final Instant ENDS = Instant.parse("2026-10-28T12:52:00Z");
    private static final Instant OPENS = STARTS.minus(Duration.ofHours(1));
    private static final UUID ROOM = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a");

    private static ScheduleBoardSlot slot(UUID scheduledBy, UUID roomUid) {
      return new ScheduleBoardSlot(
          UUID.randomUUID(), STARTS, ENDS, 3, 49, 50, scheduledBy, roomUid);
    }

    @Test
    @DisplayName("상태 경계 — opensAt 전 SCHEDULED, opensAt 정각 OPEN, startsAt 정각 LIVE, endsAt 정각 ENDED")
    void statusBoundaries() {
      assertThat(ScheduleSlotRules.status(OPENS.minusNanos(1), OPENS, STARTS, ENDS))
          .isEqualTo(Status.SCHEDULED);
      assertThat(ScheduleSlotRules.status(OPENS, OPENS, STARTS, ENDS)).isEqualTo(Status.OPEN);
      assertThat(ScheduleSlotRules.status(STARTS, OPENS, STARTS, ENDS)).isEqualTo(Status.LIVE);
      assertThat(ScheduleSlotRules.status(ENDS, OPENS, STARTS, ENDS)).isEqualTo(Status.ENDED);
    }

    @Test
    @DisplayName("취소 가능 = 운영 편성 · 이어진 방 없음 · opensAt 전")
    void deletable() {
      Instant before = OPENS.minusSeconds(1);

      assertThat(ScheduleSlotRules.deletable(slot(null, null), before, OPENS)).isTrue();
      assertThat(ScheduleSlotRules.deletable(slot(null, null), OPENS, OPENS)).isFalse();
      assertThat(ScheduleSlotRules.deletable(slot(UUID.randomUUID(), null), before, OPENS))
          .isFalse();
      assertThat(ScheduleSlotRules.deletable(slot(null, ROOM), before, OPENS)).isFalse();
    }

    @Test
    @DisplayName("방 ID — r_ + 하이픈 뺀 32자, 없으면 null")
    void roomId() {
      assertThat(ScheduleSlotRules.roomId(ROOM)).isEqualTo("r_0193f7a26c1e7b3d9a401f2e3d4c5b6a");
      assertThat(ScheduleSlotRules.roomId(null)).isNull();
    }
  }
}
