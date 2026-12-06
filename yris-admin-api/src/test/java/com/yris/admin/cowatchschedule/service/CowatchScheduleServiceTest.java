package com.yris.admin.cowatchschedule.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.common.asset.AssetUrlAssembler;
import com.yris.admin.common.config.CowatchScheduleProperties;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatchbot.service.UuidV7;
import com.yris.admin.cowatchschedule.dto.interdomain.command.CancelCowatchScheduleSlotCommand;
import com.yris.admin.cowatchschedule.dto.interdomain.command.CreateCowatchScheduleSlotCommand;
import com.yris.admin.cowatchschedule.dto.interdomain.result.CowatchScheduleResult;
import com.yris.admin.cowatchschedule.dto.interdomain.result.CowatchScheduleSlotResult;
import com.yris.admin.cowatchschedule.dto.interdomain.result.CowatchScheduleSlotResult.Status;
import com.yris.admin.cowatchschedule.exception.CowatchScheduleException;
import com.yris.admin.cowatchschedule.service.ScheduleCatalogReader.ScheduleCatalog;
import com.yris.admin.cowatchschedule.service.ScheduleCatalogReader.ScheduleEpisode;
import com.yris.admin.cowatchschedule.service.ScheduleCatalogReader.ScheduleTitle;
import com.yris.admin.cowatchschedule.service.ScheduleSlotStore.CancelOutcome;
import com.yris.admin.member.dto.interdomain.result.MemberProfileResult;
import com.yris.admin.member.service.MemberReader;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.json.JsonMapper;

/** 편성표 서비스 — 조회 조립(상태·취소 가능·이름 붙이기), 넣기 검사 순서·끝 시각·DB 오류 번역·감사, 취소 갈래·감사. */
class CowatchScheduleServiceTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  /** 2026-10-28(수) 20:00 KST. 이번 주는 10-26(월) 00:00 ~ 11-02(월) 00:00 KST. */
  private static final Instant NOW = Instant.parse("2026-10-28T11:00:00Z");

  private static final Instant WEEK_START = Instant.parse("2026-10-25T15:00:00Z");
  private static final Instant WEEK_END = Instant.parse("2026-11-01T15:00:00Z");
  private static final UUID SLOT = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a");
  private static final UUID MEMBER = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5e01");
  private static final UUID ROOM = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6f");
  private static final String ACTOR = "admin-example";

  private static final ScheduleTitle TITAN = new ScheduleTitle(3, " 진격의 거인 ", true, "covers/3.jpg");
  private static final ScheduleEpisode E1 = new ScheduleEpisode(49, 3, 1, 1, 80_049L, 1560, null);
  private static final ScheduleEpisode E2 = new ScheduleEpisode(50, 3, 1, 2, 80_050L, null, 26);

  private final ScheduleSlotReader slotReader = mock(ScheduleSlotReader.class);
  private final ScheduleCatalogReader catalogReader = mock(ScheduleCatalogReader.class);
  private final ScheduleSlotStore store = mock(ScheduleSlotStore.class);
  private final MemberReader memberReader = mock(MemberReader.class);
  private final AuditRecorder auditRecorder = mock(AuditRecorder.class);
  private final UuidV7 uuidV7 = mock(UuidV7.class);

  private final CowatchScheduleService service =
      new CowatchScheduleService(
          slotReader,
          catalogReader,
          store,
          memberReader,
          new AssetUrlAssembler("https://cdn.test/"),
          auditRecorder,
          uuidV7,
          new CowatchScheduleProperties(null, null, null),
          Clock.fixed(NOW, ZoneOffset.UTC));

  private static ScheduleBoardSlot slot(
      UUID id, Instant startsAt, Duration length, UUID scheduledBy, UUID roomUid) {
    return new ScheduleBoardSlot(
        id, startsAt, startsAt.plus(length), 3, 49, 50, scheduledBy, roomUid);
  }

  private RecordAuditCommand audited() {
    ArgumentCaptor<RecordAuditCommand> captor = ArgumentCaptor.forClass(RecordAuditCommand.class);
    verify(auditRecorder).record(captor.capture());
    return captor.getValue();
  }

  @Nested
  @DisplayName("조회")
  class Week {

    @Test
    @DisplayName("이번 주 경계로 읽고, 작품 이름(앞뒤 공백 걷음)·포스터 URL·회차 번호·회원 닉네임을 붙인다")
    void assemblesSlots() {
      UUID memberSlotId = UUID.randomUUID();
      ScheduleBoardSlot operator =
          slot(SLOT, Instant.parse("2026-10-28T13:00:00Z"), Duration.ofMinutes(52), null, null);
      ScheduleBoardSlot member =
          slot(
              memberSlotId,
              Instant.parse("2026-10-28T11:30:00Z"),
              Duration.ofMinutes(52),
              MEMBER,
              ROOM);
      when(slotReader.week(WEEK_START, WEEK_END, NOW)).thenReturn(List.of(member, operator));
      when(catalogReader.titles(any())).thenReturn(Map.of(3L, TITAN));
      when(catalogReader.episodes(any())).thenReturn(Map.of(49L, E1, 50L, E2));
      when(memberReader.findProfiles(List.of(MEMBER)))
          .thenReturn(List.of(new MemberProfileResult(MEMBER, "이리스", "123456", WEEK_START, false)));

      CowatchScheduleResult result = service.week();

      assertThat(result.weekStart()).isEqualTo(WEEK_START);
      assertThat(result.weekEnd()).isEqualTo(WEEK_END);
      CowatchScheduleSlotResult first = result.slots().get(0);
      assertThat(first.slotId()).isEqualTo(memberSlotId);
      assertThat(first.opensAt()).isEqualTo(Instant.parse("2026-10-28T10:30:00Z"));
      assertThat(first.status()).isEqualTo(Status.OPEN);
      assertThat(first.roomId()).isEqualTo("r_0193f7a26c1e7b3d9a401f2e3d4c5b6f");
      assertThat(first.deletable()).isFalse();
      assertThat(first.scheduledBy())
          .isEqualTo(new CowatchScheduleSlotResult.ScheduledBy(MEMBER, "이리스", "123456"));
      CowatchScheduleSlotResult second = result.slots().get(1);
      assertThat(second.status()).isEqualTo(Status.SCHEDULED);
      assertThat(second.deletable()).isTrue();
      assertThat(second.scheduledBy()).isNull();
      assertThat(second.roomId()).isNull();
      assertThat(second.anime())
          .isEqualTo(
              new CowatchScheduleSlotResult.Anime(3, "진격의 거인", "https://cdn.test/covers/3.jpg"));
      assertThat(second.episodeRange())
          .isEqualTo(
              new CowatchScheduleSlotResult.EpisodeRange(
                  new CowatchScheduleSlotResult.Episode(49, 1, 1),
                  new CowatchScheduleSlotResult.Episode(50, 1, 2)));
    }

    @Test
    @DisplayName("작품이 없으면(지움) 이름·포스터 null, 다른 작품 회차·없는 회차는 번호 null, 닉네임을 못 읽은 회원은 userId 만")
    void unknownParts() {
      ScheduleBoardSlot member =
          slot(SLOT, Instant.parse("2026-10-28T09:00:00Z"), Duration.ofHours(1), MEMBER, null);
      when(slotReader.week(WEEK_START, WEEK_END, NOW)).thenReturn(List.of(member));
      when(catalogReader.titles(any())).thenReturn(Map.of());
      when(catalogReader.episodes(any()))
          .thenReturn(Map.of(49L, new ScheduleEpisode(49, 7, 1, 1, 1L, 1440, null)));
      when(memberReader.findProfiles(any())).thenReturn(List.of());

      CowatchScheduleSlotResult slot = service.week().slots().getFirst();

      assertThat(slot.anime()).isEqualTo(new CowatchScheduleSlotResult.Anime(3, null, null));
      assertThat(slot.episodeRange().start())
          .isEqualTo(new CowatchScheduleSlotResult.Episode(49, null, null));
      assertThat(slot.episodeRange().end())
          .isEqualTo(new CowatchScheduleSlotResult.Episode(50, null, null));
      assertThat(slot.scheduledBy())
          .isEqualTo(new CowatchScheduleSlotResult.ScheduledBy(MEMBER, null, null));
      assertThat(slot.status()).isEqualTo(Status.ENDED);
    }

    @Test
    @DisplayName("운영 편성만이면 회원을 읽지 않는다")
    void noMemberRead() {
      when(slotReader.week(any(), any(), any()))
          .thenReturn(
              List.of(
                  slot(
                      SLOT,
                      Instant.parse("2026-10-28T10:30:00Z"),
                      Duration.ofHours(1),
                      null,
                      null)));
      when(catalogReader.titles(any())).thenReturn(Map.of(3L, TITAN));
      when(catalogReader.episodes(any())).thenReturn(Map.of());

      assertThat(service.week().slots().getFirst().status()).isEqualTo(Status.LIVE);
      verifyNoInteractions(memberReader);
    }
  }

  @Nested
  @DisplayName("넣기")
  class Create {

    private static final String BODY =
        """
        {"cowatchTitleId":3,"episodeRange":{"startCowatchEpisodeId":49,"endCowatchEpisodeId":50},
         "startsAt":"2026-10-28T21:00:00+09:00"}
        """;

    private CowatchScheduleSlotResult create(String body) {
      return service.create(new CreateCowatchScheduleSlotCommand(JSON.readTree(body), ACTOR));
    }

    private void catalog() {
      when(catalogReader.catalog(3))
          .thenReturn(Optional.of(new ScheduleCatalog(TITAN, List.of(E1, E2))));
      when(uuidV7.next(NOW)).thenReturn(SLOT);
    }

    @Test
    @DisplayName(
        "끝 시각 = 시작 + 러닝타임 합(1,560 + 26×60초), 주 시작 값과 함께 넣고, 넣은 칸을 돌려주고 감사 schedule_slot.create")
    void inserts() {
      catalog();

      CowatchScheduleSlotResult result = create(BODY);

      Instant startsAt = Instant.parse("2026-10-28T12:00:00Z");
      ScheduleBoardSlot expected =
          new ScheduleBoardSlot(
              SLOT, startsAt, startsAt.plusSeconds(1560 + 1560), 3, 49, 50, null, null);
      verify(store).insert(expected, WEEK_START, NOW);
      assertThat(result.slotId()).isEqualTo(SLOT);
      assertThat(result.endsAt()).isEqualTo(Instant.parse("2026-10-28T12:52:00Z"));
      assertThat(result.opensAt()).isEqualTo(Instant.parse("2026-10-28T11:00:00Z"));
      assertThat(result.status()).isEqualTo(Status.OPEN);
      assertThat(result.deletable()).isFalse();
      assertThat(result.scheduledBy()).isNull();
      assertThat(result.roomId()).isNull();
      assertThat(result.anime().title()).isEqualTo("진격의 거인");
      assertThat(result.episodeRange().end())
          .isEqualTo(new CowatchScheduleSlotResult.Episode(50, 1, 2));

      RecordAuditCommand audit = audited();
      assertThat(audit.action()).isEqualTo("schedule_slot.create");
      assertThat(audit.targetType()).isEqualTo("schedule_slot");
      assertThat(audit.targetId()).isNull();
      assertThat(audit.targetLabel()).isEqualTo(SLOT.toString());
      assertThat(audit.actorName()).isEqualTo(ACTOR);
      assertThat(audit.detail())
          .containsExactly(
              Map.entry("slotId", SLOT.toString()),
              Map.entry("cowatchTitleId", 3L),
              Map.entry("startsAt", "2026-10-28T12:00:00Z"),
              Map.entry("endsAt", "2026-10-28T12:52:00Z"),
              Map.entry("startCowatchEpisodeId", 49L),
              Map.entry("endCowatchEpisodeId", 50L));
    }

    @Test
    @DisplayName("검사 순서 — 시작 시각이 틀리면 작품을 읽지 않고, 작품이 안 되면 넣지 않는다")
    void validationOrder() {
      assertThatThrownBy(() -> create(BODY.replace("21:00:00", "21:15:00")))
          .isInstanceOfSatisfying(
              CowatchScheduleException.class,
              e ->
                  assertThat(e.getErrorCode()).isEqualTo(ErrorCode.COWATCH_SCHEDULE_START_INVALID));
      verifyNoInteractions(catalogReader, store, auditRecorder);

      when(catalogReader.catalog(anyLong())).thenReturn(Optional.empty());
      assertThatThrownBy(() -> create(BODY))
          .isInstanceOfSatisfying(
              CowatchScheduleException.class,
              e ->
                  assertThat(e.getErrorCode())
                      .isEqualTo(ErrorCode.COWATCH_SCHEDULE_ANIME_UNAVAILABLE));
      verifyNoInteractions(store, auditRecorder);
    }

    @Test
    @DisplayName("표 배제 제약(23P01)은 409 slot-overlap, 감사 없음")
    void overlap() {
      catalog();
      doThrow(
              new DataIntegrityViolationException(
                  "x",
                  new SQLException(
                      "ERROR: conflicting key value violates exclusion constraint"
                          + " \"ex_schedule_slot_overlap\"",
                      "23P01")))
          .when(store)
          .insert(any(), any(), any());

      assertThatThrownBy(() -> create(BODY))
          .isInstanceOfSatisfying(
              CowatchScheduleException.class,
              e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.COWATCH_SCHEDULE_SLOT_OVERLAP));
      verify(auditRecorder, never()).record(any());
    }

    @Test
    @DisplayName("표 제약이 아닌 DB 실패는 그대로 던진다(advice 가 503)")
    void otherFailure() {
      catalog();
      DataAccessResourceFailureException down = new DataAccessResourceFailureException("down");
      doThrow(down).when(store).insert(any(), any(), any());

      assertThatThrownBy(() -> create(BODY)).isSameAs(down);
    }
  }

  @Nested
  @DisplayName("취소")
  class Cancel {

    private void cancel(String slotId) {
      service.cancel(new CancelCowatchScheduleSlotCommand(slotId, ACTOR));
    }

    private void assertCancelFails(String slotId, ErrorCode code) {
      assertThatThrownBy(() -> cancel(slotId))
          .isInstanceOfSatisfying(
              CowatchScheduleException.class, e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    @Test
    @DisplayName("UUID 꼴이 아니면 404 — 저장소를 부르지 않는다(짧은 꼴·대문자 아닌 다른 글자)")
    void malformed() {
      for (String text : List.of("abc", "1-1-1-1-1", SLOT + "0", "")) {
        assertCancelFails(text, ErrorCode.COWATCH_SCHEDULE_SLOT_NOT_FOUND);
      }
      verifyNoInteractions(store);
    }

    @Test
    @DisplayName("취소 마감은 지금 + 1시간 — 취소되면 감사 schedule_slot.cancel")
    void cancels() {
      ScheduleBoardSlot cancelled =
          slot(SLOT, Instant.parse("2026-10-28T13:00:00Z"), Duration.ofMinutes(52), null, null);
      when(store.cancel(SLOT, NOW, NOW.plus(Duration.ofHours(1))))
          .thenReturn(new CancelOutcome(CancelOutcome.Kind.CANCELLED, cancelled));

      cancel(SLOT.toString().toUpperCase(Locale.ROOT));

      RecordAuditCommand audit = audited();
      assertThat(audit.action()).isEqualTo("schedule_slot.cancel");
      assertThat(audit.targetLabel()).isEqualTo(SLOT.toString());
      assertThat(audit.detail())
          .containsExactly(
              Map.entry("slotId", SLOT.toString()),
              Map.entry("cowatchTitleId", 3L),
              Map.entry("startsAt", "2026-10-28T13:00:00Z"),
              Map.entry("endsAt", "2026-10-28T13:52:00Z"));
    }

    @Test
    @DisplayName("못 취소한 까닭 — 없음 404, 회원 편성 409 not-operator, 방 열림 409 opened, 감사 없음")
    void refusals() {
      when(store.cancel(any(), any(), any()))
          .thenReturn(new CancelOutcome(CancelOutcome.Kind.NOT_FOUND, null))
          .thenReturn(new CancelOutcome(CancelOutcome.Kind.NOT_OPERATOR, null))
          .thenReturn(new CancelOutcome(CancelOutcome.Kind.OPENED, null));

      assertCancelFails(SLOT.toString(), ErrorCode.COWATCH_SCHEDULE_SLOT_NOT_FOUND);
      assertCancelFails(SLOT.toString(), ErrorCode.COWATCH_SCHEDULE_SLOT_NOT_OPERATOR);
      assertCancelFails(SLOT.toString(), ErrorCode.COWATCH_SCHEDULE_SLOT_OPENED);
      verifyNoInteractions(auditRecorder);
    }
  }
}
