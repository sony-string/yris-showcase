package com.yris.cowatch.schedule.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.asset.AssetProperties;
import com.yris.cowatch.common.asset.AssetUrlFactory;
import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.Episode;
import com.yris.cowatch.common.catalog.EpisodeLink;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.catalog.Season;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomAnime;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.schedule.dto.interdomain.command.CancelScheduleSlotCommand;
import com.yris.cowatch.schedule.dto.interdomain.command.CreateScheduleSlotCommand;
import com.yris.cowatch.schedule.dto.interdomain.result.ScheduleResult;
import com.yris.cowatch.schedule.dto.interdomain.result.ScheduleSlotResult;
import com.yris.cowatch.schedule.dto.interdomain.result.ScheduleSlotResult.ScheduledBy;
import com.yris.cowatch.schedule.dto.interdomain.result.ScheduleSlotResult.Status;
import com.yris.cowatch.schedule.repository.ScheduleSlotRepository;
import com.yris.cowatch.schedule.repository.ScheduleSlotRow;
import com.yris.cowatch.schedule.repository.SlotInsertOutcome;
import com.yris.cowatch.schedule.repository.WeekSlot;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

/** 편성 넣기·취소의 검사 순서·슬러그·시간 경계와 이번 주 조회의 상태 계산. 표 제약·조회 SQL은 표·저장소 테스트가 실제 DB에서 본다. */
class ScheduleServiceTest {

  /** 2026-10-28(수) 12:10 KST — 이번 주는 10-26(월) 00:00 KST부터. */
  private static final Instant NOW = kst("2026-10-28T12:10:00");

  private static final Instant WEEK_START = Instant.parse("2026-10-25T15:00:00Z");
  private static final Instant WEEK_END = Instant.parse("2026-11-01T15:00:00Z");

  private static final UUID MEMBER = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final UUID OTHER = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final UUID ROOM_UID = UUID.fromString("0192b3c4-5d6e-7f80-9a1b-2c3d4e5f6a7b");

  /** 진격의 거인 — 1기 1~3화(10~12), 2기 1~2화(20·21). 21은 링크 없음, 12는 넷플릭스 러닝타임 없음, 20은 러닝타임 0. */
  private static final long AOT = 3;

  /** 1시간짜리 회차 넷(30~33) — 셋이면 정확히 3시간, 넷이면 넘는다. */
  private static final long LONG_TITLE = 4;

  /** A1-T5 — 넷플릭스·TVING 링크가 있고 5화만 TVING 링크가 없는 작품(FDH-409). */
  private static final long A1_T5 = 17;

  private static final Instant STARTS_AT = kst("2026-10-28T21:00:00");

  /** 설정 기본값(application.yaml)과 같은 시간 값 — 편성 마감 5분·봇 잇기 창 1시간 5분·취소 마감 1시간·길이 상한 3시간. */
  static final ScheduleProperties PROPERTIES =
      new ScheduleProperties(
          Duration.ofMinutes(5), Duration.ofMinutes(65), Duration.ofHours(1), Duration.ofHours(3));

  private final ScheduleSlotRepository slots = mock(ScheduleSlotRepository.class);
  private final CatalogClient catalog = spy(new Titles());
  private final DisplayNameResolver displayNames = mock(DisplayNameResolver.class);
  private final ScheduleService service = serviceAt(NOW);

  private ScheduleService serviceAt(Instant now) {
    return new ScheduleService(
        slots,
        catalog,
        displayNames,
        new AssetUrlFactory(new AssetProperties("https://asset.test")),
        Clock.fixed(now, ZoneOffset.UTC),
        PROPERTIES);
  }

  @BeforeEach
  void insertsByDefault() {
    when(slots.insert(any(), any())).thenReturn(SlotInsertOutcome.INSERTED);
    when(displayNames.resolve(anySet()))
        .thenReturn(
            Map.of(
                MEMBER, new com.yris.cowatch.common.profile.DisplayName(MEMBER, "이리스", "001234")));
  }

  private static Instant kst(String localDateTime) {
    return OffsetDateTime.parse(localDateTime + "+09:00").toInstant();
  }

  private static CreateScheduleSlotCommand command(
      long titleId, long start, long end, Instant startsAt) {
    return new CreateScheduleSlotCommand(MEMBER, titleId, start, end, startsAt, UsageContext.NONE);
  }

  private static CreateScheduleSlotCommand command(
      long titleId, long start, long end, Instant startsAt, OttProvider provider) {
    return new CreateScheduleSlotCommand(
        MEMBER, titleId, start, end, startsAt, UsageContext.NONE, provider);
  }

  private static Episode linked(long id, int number, Integer runtimeSec) {
    return new Episode(
        id, null, number, "8100" + id, "https://www.netflix.com/watch/8100" + id, "OK", runtimeSec);
  }

  /** 테스트 작품 조회 — 지원 작품은 둘뿐이다. */
  private static class Titles implements CatalogClient {

    @Override
    public Optional<SupportedTitle> findSupportedTitle(long cowatchTitleId) {
      if (cowatchTitleId == AOT) {
        return Optional.of(
            new SupportedTitle(
                AOT,
                120L,
                new AnimeTitle("진격의 거인", "Attack on Titan"),
                "covers/aot.jpg",
                null,
                List.of(
                    // 시즌 순서를 뒤집어 넣어도 (시즌, 화) 순으로 센다.
                    new Season(
                        2,
                        List.of(
                            linked(20, 1, 0),
                            new Episode(21, null, 2, null, null, "MISSING", 1440))),
                    new Season(
                        1,
                        List.of(linked(10, 1, 1500), linked(11, 2, 1620), linked(12, 3, null))))));
      }
      if (cowatchTitleId == A1_T5) {
        // A1-T5 — 4127~4134에 넷플릭스(1,560초)·TVING(1,446초) 링크, 4131(5화)만 TVING 링크가 없다(FDH-409 §4).
        List<Episode> episodes = new ArrayList<>();
        for (int number = 1; number <= 8; number++) {
          long id = 4126 + number;
          String tvingVideoId = "E%09d".formatted(3_278_305 + number);
          List<EpisodeLink> links =
              number == 5
                  ? List.of(EpisodeLink.of(OttProvider.NETFLIX, "8100" + id, 1560))
                  : List.of(
                      EpisodeLink.of(OttProvider.NETFLIX, "8100" + id, 1560),
                      EpisodeLink.of(OttProvider.TVING, tvingVideoId, 1446));
          episodes.add(
              new Episode(
                  id,
                  null,
                  number,
                  "8100" + id,
                  "https://www.netflix.com/watch/8100" + id,
                  "OK",
                  1560,
                  links));
        }
        return Optional.of(
            new SupportedTitle(A1_T5, 9L, null, null, null, List.of(new Season(2, episodes))));
      }
      if (cowatchTitleId == LONG_TITLE) {
        return Optional.of(
            new SupportedTitle(
                LONG_TITLE,
                null,
                null,
                null,
                null,
                List.of(
                    new Season(
                        1,
                        List.of(
                            linked(30, 1, 3600),
                            linked(31, 2, 3600),
                            linked(32, 3, 3600),
                            linked(33, 4, 3600))))));
      }
      return Optional.empty();
    }
  }

  private static void assertRejected(ThrowingCallable call, ScheduleErrorCode expected) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            ScheduleException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
  }

  private static void assertRejected(ThrowingCallable call, RoomErrorCode expected) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            RoomAccessException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
  }

  @Nested
  @DisplayName("넣기")
  class Create {

    @Test
    @DisplayName("1화~2화를 수 21:00 KST에 넣으면 끝은 러닝타임 합 뒤, 주는 그 주 월 00:00 KST, 상태는 SCHEDULED다")
    void createsSlot() {
      ScheduleSlotResult slot = service.create(command(AOT, 10, 11, STARTS_AT));

      ArgumentCaptor<ScheduleSlotRow> row = ArgumentCaptor.forClass(ScheduleSlotRow.class);
      verify(slots).insert(row.capture(), any());
      assertThat(row.getValue().weekStart()).isEqualTo(WEEK_START);
      assertThat(row.getValue().startsAt()).isEqualTo(Instant.parse("2026-10-28T12:00:00Z"));
      assertThat(row.getValue().endsAt()).isEqualTo(STARTS_AT.plusSeconds(1500 + 1620));
      assertThat(row.getValue().scheduledBy()).isEqualTo(MEMBER);
      assertThat(row.getValue().roomUid()).isNull();
      assertThat(row.getValue().id().version()).as("UUID v7").isEqualTo(7);

      assertThat(slot.slotId()).isEqualTo(row.getValue().id());
      assertThat(slot.startsAt()).isEqualTo(STARTS_AT);
      assertThat(slot.endsAt()).isEqualTo(row.getValue().endsAt());
      assertThat(slot.anime())
          .isEqualTo(
              new RoomAnime(
                  AOT,
                  120L,
                  new AnimeTitle("진격의 거인", "Attack on Titan"),
                  "https://asset.test/covers/aot.jpg",
                  "https://asset.test/covers/aot.jpg"));
      assertThat(slot.episodeRange())
          .isEqualTo(new EpisodeRange(new EpisodeRef(10, 1, 1), new EpisodeRef(11, 1, 2)));
      assertThat(slot.scheduledBy()).isEqualTo(new ScheduledBy(MEMBER, "이리스", "001234"));
      assertThat(slot.status()).isEqualTo(Status.SCHEDULED);
      assertThat(slot.roomId()).isNull();
      verify(slots, never()).tmdbRuntimeMinutes(anyCollection());
    }

    @Test
    @DisplayName("닉네임을 풀지 못해도 넣고, 편성한 회원 칸은 uid를 싣고 닉네임 두 칸만 null이다")
    void createsWithoutNickname() {
      when(displayNames.resolve(anySet())).thenThrow(new IllegalStateException("core down"));

      ScheduleSlotResult slot = service.create(command(AOT, 10, 10, STARTS_AT));

      assertThat(slot.scheduledBy()).isEqualTo(new ScheduledBy(MEMBER, null, null));
    }

    @Test
    @DisplayName("시스템 계정 토큰이면 403 system-account-forbidden — 작품·표를 보지 않는다")
    void rejectsSystemAccount() {
      CreateScheduleSlotCommand bot =
          new CreateScheduleSlotCommand(
              MEMBER, AOT, 10, 11, STARTS_AT, new UsageContext(null, false, null, true));

      assertRejected(() -> service.create(bot), ScheduleErrorCode.SYSTEM_ACCOUNT_FORBIDDEN);
      verifyNoInteractions(catalog, slots);
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(
        strings = {
          "2026-10-28T21:15:00", // 30분 단위 아님
          "2026-10-28T21:00:30", // 초가 0이 아님
          "2026-10-28T21:00:00.001", // 나노초가 0이 아님
          "2026-10-28T11:30:00", // 지난 시각
          "2026-11-02T00:00:00", // 다음 주 월 00:00 KST
          "2026-10-25T23:30:00" // 지난 주
        })
    @DisplayName("시작 시각이 규칙 밖이면 422 slot-start-invalid — 작품보다 먼저 본다")
    void rejectsInvalidStart(String localStart) {
      assertRejected(
          () -> service.create(command(99, 10, 11, kst(localStart))),
          ScheduleErrorCode.SLOT_START_INVALID);
      verifyNoInteractions(catalog, slots);
    }

    @Test
    @DisplayName("편성 마감 경계 — 시작까지 정확히 5분이면 422 slot-start-invalid, 5분 + 1ns 남은 30분 단위는 받는다")
    void appliesMinLeadBoundary() {
      Instant startsAt = kst("2026-10-28T12:30:00");

      assertRejected(
          () ->
              serviceAt(startsAt.minus(Duration.ofMinutes(5)))
                  .create(command(AOT, 10, 11, startsAt)),
          ScheduleErrorCode.SLOT_START_INVALID);
      verifyNoInteractions(catalog, slots);

      ScheduleSlotResult slot =
          serviceAt(startsAt.minus(Duration.ofMinutes(5)).minusNanos(1))
              .create(command(AOT, 10, 11, startsAt));
      assertThat(slot.startsAt()).isEqualTo(startsAt);
    }

    @Test
    @DisplayName("편성 마감은 설정값을 따른다 — 정확히 5분 남은 칸은 거절, 그다음 30분 단위(35분 남음)는 받는다")
    void acceptsNextHalfHourAfterMinLead() {
      Instant now = kst("2026-10-28T12:25:00");

      assertRejected(
          () -> serviceAt(now).create(command(AOT, 10, 11, kst("2026-10-28T12:30:00"))),
          ScheduleErrorCode.SLOT_START_INVALID);
      assertThat(serviceAt(now).create(command(AOT, 10, 11, kst("2026-10-28T13:00:00"))).status())
          .isEqualTo(Status.SCHEDULED);
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"2026-10-28T12:30:00", "2026-11-01T23:30:00"})
    @DisplayName("5분 넘게 남은 이번 주 30분 단위는 받는다 — 20분 남은 칸도 되고, 일 23:30 KST에 시작해 다음 주로 넘어가도 된다")
    void acceptsValidStart(String localStart) {
      ScheduleSlotResult slot = service.create(command(AOT, 10, 11, kst(localStart)));

      assertThat(slot.status()).isEqualTo(Status.SCHEDULED);
      verify(slots).existsForMember(MEMBER, WEEK_START);
    }

    @Test
    @DisplayName("지원 목록에 없는 작품이면 422 anime-not-supported — 방 만들기와 같은 슬러그")
    void rejectsUnsupportedAnime() {
      assertRejected(
          () -> service.create(command(99, 10, 11, STARTS_AT)), RoomErrorCode.ANIME_NOT_SUPPORTED);
      verifyNoInteractions(slots);
    }

    @ParameterizedTest(name = "[{0}~{1}]")
    @CsvSource({
      "999, 11", // 시작 회차가 그 작품에 없음
      "10, 999", // 끝 회차가 그 작품에 없음
      "11, 10", // 시작이 끝보다 뒤
      "20, 10", // 시즌을 거꾸로 걸침
      "12, 21", // 링크 없는 회차가 끼어 있음
      "21, 21" // 링크 없는 회차 하나
    })
    @DisplayName("회차 범위가 틀리거나 링크 없는 회차가 있으면 422 episode-range-invalid")
    void rejectsInvalidRange(long start, long end) {
      when(slots.tmdbRuntimeMinutes(anyCollection())).thenReturn(Map.of(12L, 24));

      assertRejected(
          () -> service.create(command(AOT, start, end, STARTS_AT)),
          RoomErrorCode.EPISODE_RANGE_INVALID);
      verify(slots, never()).insert(any(), any());
    }

    @Test
    @DisplayName(
        "FDH-409 케이스 65 — A1-T5를 TVING으로 4130~4132 편성하면 가운데 4131에 TVING 링크가 없어 422 episode-range-invalid이고"
            + " 넣지 않는다")
    void rejectsTvingGap() {
      assertRejected(
          () -> service.create(command(A1_T5, 4130, 4132, STARTS_AT, OttProvider.TVING)),
          RoomErrorCode.EPISODE_RANGE_INVALID);
      verify(slots, never()).insert(any(), any());
    }

    @Test
    @DisplayName(
        "FDH-409 — TVING 4127~4130 편성은 끝 = 시작 + 1,446초 × 4(5,784초)·행과 결과 provider TVING, 넷플릭스는 1,560초 × 4(6,240초)다")
    void tvingRuntimeSum() {
      ScheduleSlotResult tving =
          service.create(command(A1_T5, 4127, 4130, STARTS_AT, OttProvider.TVING));

      ArgumentCaptor<ScheduleSlotRow> row = ArgumentCaptor.forClass(ScheduleSlotRow.class);
      verify(slots).insert(row.capture(), any());
      assertThat(row.getValue().provider()).isEqualTo(OttProvider.TVING);
      assertThat(tving.endsAt()).isEqualTo(STARTS_AT.plusSeconds(5_784));
      assertThat(tving.provider()).isEqualTo(OttProvider.TVING);

      ScheduleSlotResult netflix = service.create(command(A1_T5, 4127, 4130, STARTS_AT));
      assertThat(netflix.endsAt()).isEqualTo(STARTS_AT.plusSeconds(6_240));
      assertThat(netflix.provider()).isEqualTo(OttProvider.NETFLIX);
      verify(slots, never()).tmdbRuntimeMinutes(anyCollection());
    }

    @Test
    @DisplayName("넷플릭스 러닝타임이 없거나 0이면 TMDB 분 × 60으로 센다 — 그 회차만 묻는다")
    void fallsBackToTmdbMinutes() {
      when(slots.tmdbRuntimeMinutes(anyCollection())).thenReturn(Map.of(12L, 24, 20L, 23));

      ScheduleSlotResult slot = service.create(command(AOT, 11, 20, STARTS_AT));

      assertThat(slot.endsAt()).isEqualTo(STARTS_AT.plusSeconds(1620 + 24 * 60 + 23 * 60));
      verify(slots).tmdbRuntimeMinutes(List.of(12L, 20L));
    }

    @Test
    @DisplayName("링크는 있지만 넷플릭스·TMDB 러닝타임이 둘 다 없는 회차가 있으면 422 episode-range-invalid")
    void rejectsUnknownRuntime() {
      when(slots.tmdbRuntimeMinutes(anyCollection())).thenReturn(Map.of());

      assertRejected(
          () -> service.create(command(AOT, 11, 12, STARTS_AT)),
          RoomErrorCode.EPISODE_RANGE_INVALID);
      verify(slots, never()).insert(any(), any());
    }

    @Test
    @DisplayName("러닝타임 합이 정확히 3시간이면 받고, 넘으면 422 episode-range-invalid")
    void capsTotalRuntimeAtThreeHours() {
      ScheduleSlotResult slot = service.create(command(LONG_TITLE, 30, 32, STARTS_AT));
      assertThat(slot.endsAt()).isEqualTo(STARTS_AT.plusSeconds(10_800));
      assertThat(slot.anime())
          .as("작품명이 없어도 객체로 싣는다")
          .isEqualTo(new RoomAnime(LONG_TITLE, null, new AnimeTitle(null, null), null, null));

      assertRejected(
          () -> service.create(command(LONG_TITLE, 30, 33, STARTS_AT)),
          RoomErrorCode.EPISODE_RANGE_INVALID);
    }

    @Test
    @DisplayName("그 주에 이미 넣었으면 409 slot-limit — 겹침보다 먼저 보고 넣지 않는다")
    void rejectsSecondSlotInWeek() {
      when(slots.existsForMember(MEMBER, WEEK_START)).thenReturn(true);
      when(slots.overlaps(any(), any())).thenReturn(true);

      assertRejected(
          () -> service.create(command(AOT, 10, 11, STARTS_AT)), ScheduleErrorCode.SLOT_LIMIT);
      verify(slots, never()).overlaps(any(), any());
      verify(slots, never()).insert(any(), any());
    }

    @Test
    @DisplayName("다른 편성과 겹치면 409 slot-overlap — 겹침 확인은 [시작, 끝) 그대로 묻는다")
    void rejectsOverlap() {
      when(slots.overlaps(STARTS_AT, STARTS_AT.plusSeconds(1500))).thenReturn(true);

      assertRejected(
          () -> service.create(command(AOT, 10, 10, STARTS_AT)), ScheduleErrorCode.SLOT_OVERLAP);
      verify(slots, never()).insert(any(), any());
    }

    @Test
    @DisplayName("미리 확인을 지나쳐 DB 제약에 걸려도 같은 슬러그다 — 겹침 배제는 slot-overlap, 회원·주 유일은 slot-limit")
    void mapsConstraintRaces() {
      when(slots.insert(any(), any()))
          .thenReturn(SlotInsertOutcome.OVERLAP, SlotInsertOutcome.MEMBER_WEEK_TAKEN);

      assertRejected(
          () -> service.create(command(AOT, 10, 11, STARTS_AT)), ScheduleErrorCode.SLOT_OVERLAP);
      assertRejected(
          () -> service.create(command(AOT, 10, 11, STARTS_AT)), ScheduleErrorCode.SLOT_LIMIT);
      verify(slots, times(2)).insert(any(), any());
    }
  }

  @Nested
  @DisplayName("이번 주 조회")
  class Week {

    private ScheduleSlotRow row(Instant startsAt, long runtimeSec, UUID scheduledBy, UUID room) {
      return new ScheduleSlotRow(
          UUID.randomUUID(),
          ScheduleWeek.of(startsAt).start(),
          startsAt,
          startsAt.plusSeconds(runtimeSec),
          AOT,
          10,
          11,
          scheduledBy,
          room,
          null);
    }

    @Test
    @DisplayName("이번 주 경계와 지금으로 고르고, 응답에 주 시작·끝을 싣는다")
    void queriesThisWeek() {
      when(slots.findWeek(WEEK_START, WEEK_END, NOW)).thenReturn(List.of());

      ScheduleResult week = service.week();

      assertThat(week.weekStart()).isEqualTo(WEEK_START);
      assertThat(week.weekEnd()).isEqualTo(WEEK_END);
      assertThat(week.slots()).isEmpty();
      verifyNoInteractions(displayNames);
    }

    @Test
    @DisplayName(
        "상태 — 방 없음 SCHEDULED, 산 방·시작 전 OPEN, 산 방·시작 뒤 LIVE, 마지막 화 완료로 끝난 방은 끝 시각 전이어도 ENDED,"
            + " 다른 이유(EMPTY_TIMEOUT)로 끝난 방은 끝 시각 전이면 SCHEDULED, 끝 시각 지남은 산 방이어도 ENDED")
    void derivesStatus() {
      Instant past = NOW.minusSeconds(600);
      Instant soon = NOW.plusSeconds(600);
      when(slots.findWeek(WEEK_START, WEEK_END, NOW))
          .thenReturn(
              List.of(
                  new WeekSlot(row(STARTS_AT, 3000, MEMBER, null), null),
                  new WeekSlot(row(soon, 3000, MEMBER, ROOM_UID), RoomStatus.LIVE),
                  new WeekSlot(row(past, 3000, MEMBER, ROOM_UID), RoomStatus.LIVE),
                  new WeekSlot(
                      row(past, 3000, MEMBER, ROOM_UID), RoomStatus.ENDED, "EPISODE_COMPLETED"),
                  new WeekSlot(
                      row(past, 3000, MEMBER, ROOM_UID), RoomStatus.ENDED, "EMPTY_TIMEOUT"),
                  new WeekSlot(
                      row(past.minusSeconds(3000), 3000, MEMBER, ROOM_UID), RoomStatus.LIVE),
                  new WeekSlot(row(past.minusSeconds(3000), 3000, MEMBER, null), null),
                  new WeekSlot(row(soon, 3000, MEMBER, ROOM_UID), null)));

      List<ScheduleSlotResult> listed = service.week().slots();

      assertThat(listed)
          .extracting(ScheduleSlotResult::status)
          .containsExactly(
              Status.SCHEDULED,
              Status.OPEN,
              Status.LIVE,
              Status.ENDED,
              Status.SCHEDULED,
              Status.ENDED,
              Status.ENDED,
              Status.SCHEDULED);
      assertThat(listed)
          .extracting(ScheduleSlotResult::roomId)
          .containsExactly(
              null,
              "r_0192b3c45d6e7f809a1b2c3d4e5f6a7b",
              "r_0192b3c45d6e7f809a1b2c3d4e5f6a7b",
              null,
              null,
              null,
              null,
              null);
    }

    @Test
    @DisplayName("지난 주에 시작해 아직 안 끝난 편성(일 23:30 → 월 00:20)은 새 주에도 싣는다 — 이어진 방이 살아 있으면 LIVE")
    void carriesOverRunningSlot() {
      Instant mondayNow = kst("2026-11-02T00:05:00");
      ScheduleService monday = serviceAt(mondayNow);
      ScheduleSlotRow sunday = row(kst("2026-11-01T23:30:00"), 3000, MEMBER, ROOM_UID);
      when(slots.findWeek(WEEK_END, WEEK_END.plusSeconds(7 * 24 * 3600), mondayNow))
          .thenReturn(List.of(new WeekSlot(sunday, RoomStatus.LIVE)));

      ScheduleResult week = monday.week();

      assertThat(week.weekStart()).isEqualTo(WEEK_END);
      assertThat(week.slots())
          .singleElement()
          .satisfies(
              s -> {
                assertThat(s.slotId()).isEqualTo(sunday.id());
                assertThat(s.status()).isEqualTo(Status.LIVE);
              });
    }

    @Test
    @DisplayName("작품은 작품마다 한 번 조회하고, 지원 목록에서 빠진 작품은 같이보기 ID만 남기고 번호를 null로 둔다")
    void degradesMissingTitle() {
      ScheduleSlotRow gone =
          new ScheduleSlotRow(
              UUID.randomUUID(),
              WEEK_START,
              STARTS_AT,
              STARTS_AT.plusSeconds(60),
              99,
              501,
              502,
              MEMBER,
              null,
              null);
      when(slots.findWeek(WEEK_START, WEEK_END, NOW))
          .thenReturn(
              List.of(
                  new WeekSlot(row(STARTS_AT.minusSeconds(7200), 3000, MEMBER, null), null),
                  new WeekSlot(row(STARTS_AT.minusSeconds(3600), 3000, MEMBER, null), null),
                  new WeekSlot(gone, null)));

      List<ScheduleSlotResult> listed = service.week().slots();

      verify(catalog, times(1)).findSupportedTitle(AOT);
      verify(catalog, times(1)).findSupportedTitle(99);
      assertThat(listed.get(0).anime().title())
          .isEqualTo(new AnimeTitle("진격의 거인", "Attack on Titan"));
      assertThat(listed.get(2).anime())
          .isEqualTo(new RoomAnime(99, null, new AnimeTitle(null, null), null, null));
      assertThat(listed.get(2).episodeRange())
          .isEqualTo(
              new EpisodeRange(new EpisodeRef(501, null, null), new EpisodeRef(502, null, null)));
    }

    @Test
    @DisplayName("편성한 회원 — 운영 편성은 null, 닉네임을 못 푼 회원은 uid만 싣고 닉네임 두 칸이 null, 회원은 한 번에 푼다")
    void resolvesScheduledBy() {
      when(slots.findWeek(WEEK_START, WEEK_END, NOW))
          .thenReturn(
              List.of(
                  new WeekSlot(row(STARTS_AT.minusSeconds(7200), 3000, MEMBER, null), null),
                  new WeekSlot(row(STARTS_AT.minusSeconds(3600), 3000, null, null), null),
                  new WeekSlot(row(STARTS_AT, 3000, OTHER, null), null)));

      List<ScheduleSlotResult> listed = service.week().slots();

      assertThat(listed)
          .extracting(ScheduleSlotResult::scheduledBy)
          .containsExactly(
              new ScheduledBy(MEMBER, "이리스", "001234"), null, new ScheduledBy(OTHER, null, null));
      verify(displayNames).resolve(Set.of(MEMBER, OTHER));
    }

    @Test
    @DisplayName("닉네임 조회가 실패해도 편성표는 내고, 회원 칸은 uid를 싣고 닉네임 두 칸만 null이다")
    void survivesNicknameFailure() {
      when(displayNames.resolve(anySet())).thenThrow(new IllegalStateException("core down"));
      when(slots.findWeek(WEEK_START, WEEK_END, NOW))
          .thenReturn(List.of(new WeekSlot(row(STARTS_AT, 3000, MEMBER, null), null)));

      assertThat(service.week().slots())
          .extracting(ScheduleSlotResult::scheduledBy)
          .containsExactly(new ScheduledBy(MEMBER, null, null));
    }
  }

  @Nested
  @DisplayName("회원 취소")
  class Cancel {

    private static final UUID SLOT = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a");

    private static CancelScheduleSlotCommand cancel(UUID user, String slotId) {
      return new CancelScheduleSlotCommand(user, slotId, UsageContext.NONE);
    }

    /** 수 21:00 KST 시작 편성 한 행이 잠금 조회에 나온다. */
    private void slotOf(UUID scheduledBy, UUID roomUid) {
      when(slots.findForUpdate(SLOT))
          .thenReturn(
              Optional.of(
                  new WeekSlot(
                      new ScheduleSlotRow(
                          SLOT,
                          WEEK_START,
                          STARTS_AT,
                          STARTS_AT.plusSeconds(3000),
                          AOT,
                          10,
                          11,
                          scheduledBy,
                          roomUid,
                          null),
                      roomUid == null ? null : RoomStatus.ENDED,
                      roomUid == null ? null : "EMPTY_TIMEOUT")));
    }

    @Test
    @DisplayName("내 편성을 취소하면 잠금 조회 뒤 취소 시각을 지금으로 채운다")
    void cancelsOwnSlot() {
      slotOf(MEMBER, null);

      service.cancel(cancel(MEMBER, SLOT.toString()));

      verify(slots).findForUpdate(SLOT);
      verify(slots).cancel(SLOT, NOW);
    }

    @Test
    @DisplayName("취소 마감 경계 — 시작 1시간 전 직전(1ns 전)까지는 취소하고, 정확히 시작 1시간 전이면 409 slot-cancel-closed")
    void appliesCancelBoundary() {
      slotOf(MEMBER, null);
      Instant closes = STARTS_AT.minus(Duration.ofHours(1));

      assertRejected(
          () -> serviceAt(closes).cancel(cancel(MEMBER, SLOT.toString())),
          ScheduleErrorCode.SLOT_CANCEL_CLOSED);
      assertRejected(
          () -> serviceAt(STARTS_AT).cancel(cancel(MEMBER, SLOT.toString())),
          ScheduleErrorCode.SLOT_CANCEL_CLOSED);
      verify(slots, never()).cancel(any(), any());

      serviceAt(closes.minusNanos(1)).cancel(cancel(MEMBER, SLOT.toString()));
      verify(slots).cancel(SLOT, closes.minusNanos(1));
    }

    @Test
    @DisplayName("방이 이어진 편성은 그 방이 끝났어도 시각과 관계없이 409 slot-cancel-closed")
    void rejectsLinkedSlot() {
      slotOf(MEMBER, ROOM_UID);

      assertRejected(
          () -> service.cancel(cancel(MEMBER, SLOT.toString())),
          ScheduleErrorCode.SLOT_CANCEL_CLOSED);
      verify(slots, never()).cancel(any(), any());
    }

    @Test
    @DisplayName("시스템 계정 토큰이면 403 system-account-forbidden — 편성 ID 꼴·표를 보지 않는다")
    void rejectsSystemAccount() {
      assertRejected(
          () ->
              service.cancel(
                  new CancelScheduleSlotCommand(
                      MEMBER, "not-a-uuid", new UsageContext(null, false, null, true))),
          ScheduleErrorCode.SYSTEM_ACCOUNT_FORBIDDEN);
      verifyNoInteractions(slots);
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"not-a-uuid", "0193f7a26c1e7b3d9a401f2e3d4c5b6a", "r_0193f7a2"})
    @DisplayName("편성 ID가 UUID 꼴이 아니면 표를 보지 않고 404 schedule-slot-not-found")
    void rejectsMalformedId(String slotId) {
      assertRejected(
          () -> service.cancel(cancel(MEMBER, slotId)), ScheduleErrorCode.SCHEDULE_SLOT_NOT_FOUND);
      verifyNoInteractions(slots);
    }

    @Test
    @DisplayName("없거나 이미 취소된 편성(잠금 조회가 빈 값)은 404 schedule-slot-not-found")
    void rejectsMissingOrCancelled() {
      when(slots.findForUpdate(SLOT)).thenReturn(Optional.empty());

      assertRejected(
          () -> service.cancel(cancel(MEMBER, SLOT.toString())),
          ScheduleErrorCode.SCHEDULE_SLOT_NOT_FOUND);
      verify(slots, never()).cancel(any(), any());
    }

    @Test
    @DisplayName("남의 편성·운영 편성은 403 slot-not-owner — 방이 이어졌거나 마감이 지났어도 이것이 먼저다")
    void rejectsOthersSlot() {
      slotOf(OTHER, ROOM_UID);
      assertRejected(
          () -> serviceAt(STARTS_AT).cancel(cancel(MEMBER, SLOT.toString())),
          ScheduleErrorCode.SLOT_NOT_OWNER);

      slotOf(null, null);
      assertRejected(
          () -> service.cancel(cancel(MEMBER, SLOT.toString())), ScheduleErrorCode.SLOT_NOT_OWNER);
      verify(slots, never()).cancel(any(), any());
    }

    @Test
    @DisplayName("새 슬러그는 계약 값 그대로 — slot-not-owner 403, slot-cancel-closed 409")
    void exposesContractSlugs() {
      assertThat(ScheduleErrorCode.SLOT_NOT_OWNER.slug()).isEqualTo("slot-not-owner");
      assertThat(ScheduleErrorCode.SLOT_NOT_OWNER.status().value()).isEqualTo(403);
      assertThat(ScheduleErrorCode.SLOT_CANCEL_CLOSED.slug()).isEqualTo("slot-cancel-closed");
      assertThat(ScheduleErrorCode.SLOT_CANCEL_CLOSED.status().value()).isEqualTo(409);
    }
  }
}
