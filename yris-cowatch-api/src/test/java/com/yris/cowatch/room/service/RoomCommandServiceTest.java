package com.yris.cowatch.room.service;

import static com.yris.cowatch.room.service.RoomFixtures.GUEST;
import static com.yris.cowatch.room.service.RoomFixtures.HOST;
import static com.yris.cowatch.room.service.RoomFixtures.ROOM;
import static com.yris.cowatch.room.service.RoomFixtures.endedRow;
import static com.yris.cowatch.room.service.RoomFixtures.openState;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.event.RoomCreated;
import com.yris.cowatch.common.event.RoomJoined;
import com.yris.cowatch.common.exception.InvalidRequestException;
import com.yris.cowatch.common.profile.GuestRoomNaming;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.common.security.JoinCodeHasher;
import com.yris.cowatch.common.stub.FixedCatalogClient;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.common.usage.UsageEventRecorder;
import com.yris.cowatch.room.dto.interdomain.command.CreateRoomCommand;
import com.yris.cowatch.room.entity.Room;
import com.yris.cowatch.room.moderation.RoomTitleModerator;
import com.yris.cowatch.room.moderation.Verdict;
import com.yris.cowatch.room.repository.JoinGate;
import com.yris.cowatch.room.repository.JoinOutcome;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.room.repository.RoomSummary;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.QueryTimeoutException;

/**
 * 공개방 생성·입장의 호출 스레드 판정 — 검사 순서와 거부마다 뒤 단계를 건드리지 않는지. RDS·Redis 쓰기 자체는 통합 테스트가 실제 컨테이너 위에서 본다.
 */
class RoomCommandServiceTest {

  private static final Instant NOW = Instant.parse("2026-09-30T01:00:00Z");

  private final RoomTitleModerator moderator = mock(RoomTitleModerator.class);
  private final CatalogClient catalog = spy(new FixedCatalogClient());
  private final RoomRedisRepository redis = mock(RoomRedisRepository.class);
  private final RoomRowRepository rows = mock(RoomRowRepository.class);
  private final RoomWriter writer = mock(RoomWriter.class);
  private final RoomLookup lookup = mock(RoomLookup.class);
  private final SnapshotAssembler snapshots = mock(SnapshotAssembler.class);
  private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
  private final JoinCodeHasher hasher = mock(JoinCodeHasher.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final UsageEventRecorder usageEvents = mock(UsageEventRecorder.class);
  private final GuestRoomNaming naming = mock(GuestRoomNaming.class);
  private final RoomCommandService service = serviceWith(lookup);

  private static final RoomProperties PROPERTIES =
      new RoomProperties(
          1,
          50,
          Duration.ofSeconds(10),
          Duration.ofHours(24),
          new RoomProperties.Record(
              List.of(Duration.ofMillis(200)),
              Duration.ofSeconds(30),
              2,
              1000,
              Duration.ofSeconds(60),
              Duration.ofSeconds(20)),
          new RoomProperties.JoinAttempts(0, Duration.ZERO)); // [비공개] 운영 값은 공개 저장소에서 제외

  private RoomCommandService serviceWith(RoomLookup roomLookup) {
    return new RoomCommandService(
        moderator,
        catalog,
        redis,
        rows,
        writer,
        roomLookup,
        snapshots,
        events,
        PROPERTIES,
        meters,
        Clock.fixed(NOW, ZoneOffset.UTC),
        hasher,
        usageEvents,
        naming);
  }

  private static CreateRoomCommand command(
      RoomVisibility visibility, long titleId, long start, long end, String joinCode) {
    return new CreateRoomCommand(
        HOST, "  3기 정주행  ", visibility, titleId, start, end, joinCode, UsageContext.NONE);
  }

  /** 같은 명령을 TVING 방으로. */
  private static CreateRoomCommand tving(CreateRoomCommand command) {
    return new CreateRoomCommand(
        command.userId(),
        command.title(),
        command.visibility(),
        command.cowatchTitleId(),
        command.startCowatchEpisodeId(),
        command.endCowatchEpisodeId(),
        command.joinCode(),
        command.usage(),
        command.scheduleSlotId(),
        OttProvider.TVING);
  }

  private static CreateRoomCommand a1Room() {
    return command(RoomVisibility.PUBLIC, 17, 4127, 4138, null);
  }

  @Nested
  @DisplayName("생성")
  class Create {

    @BeforeEach
    void passModeration() {
      when(moderator.check(anyString())).thenReturn(Verdict.passed());
    }

    @ParameterizedTest(name = "[{0}]")
    @NullAndEmptySource
    @ValueSource(strings = {"ab!", "abc", "aaaaaaaaaaaaaaaaaaaaa"})
    @DisplayName("비번방의 입장 코드 누락·형식 위반은 금칙어·작품 조회·해시 전에 invalid-request다")
    void rejectsPrivateCodeBeforeLookups(String code) {
      assertThatThrownBy(
              () -> service.create(command(RoomVisibility.PRIVATE, 17, 4127, 4138, code)))
          .isInstanceOfSatisfying(
              InvalidRequestException.class,
              e -> assertThat(e.getMessage()).isEqualTo("joinCode 형식이 올바르지 않습니다"));

      verifyNoInteractions(moderator, catalog, redis, writer, hasher);
    }

    @Test
    @DisplayName("공개방의 입장 코드는 금칙어·작품 조회·해시 전에 invalid-request다")
    void rejectsPublicCodeBeforeLookups() {
      assertThatThrownBy(() -> service.create(command(RoomVisibility.PUBLIC, 17, 4127, 4138, "a")))
          .isInstanceOf(InvalidRequestException.class);

      verifyNoInteractions(moderator, catalog, redis, writer, hasher);
    }

    @Test
    @DisplayName("금칙어가 걸리면 작품 조회 전에 room-title-rejected다")
    void rejectsForbiddenTitleBeforeCatalog() {
      when(moderator.check("3기 정주행")).thenReturn(Verdict.rejected("x", "y"));

      assertRejected(() -> service.create(a1Room()), RoomErrorCode.ROOM_TITLE_REJECTED);

      verifyNoInteractions(catalog, redis, writer);
    }

    @Test
    @DisplayName("지원하지 않는 작품과 틀린 회차 범위는 생성 잠금 전에 거절한다")
    void rejectsCatalogBeforeLock() {
      assertRejected(
          () -> service.create(command(RoomVisibility.PUBLIC, 99, 4127, 4138, null)),
          RoomErrorCode.ANIME_NOT_SUPPORTED);
      assertRejected(
          () -> service.create(command(RoomVisibility.PUBLIC, 17, 4131, 4127, null)),
          RoomErrorCode.EPISODE_RANGE_INVALID);
      assertRejected(
          () -> service.create(command(RoomVisibility.PUBLIC, 17, 4127, 2301, null)),
          RoomErrorCode.EPISODE_RANGE_INVALID);

      verifyNoInteractions(redis, writer);
    }

    @Test
    @DisplayName(
        "FDH-409 케이스 34 — 지원하지 않는 작품 98을 TVING으로 열면 링크 검사 전에 anime-not-supported이고, 시작 회차에 TVING 링크가"
            + " 없으면(A2) 생성 잠금 전에 episode-range-invalid다")
    void rejectsTvingCatalogBeforeLock() {
      assertRejected(
          () -> service.create(tving(command(RoomVisibility.PUBLIC, 98, 4127, 4138, null))),
          RoomErrorCode.ANIME_NOT_SUPPORTED);
      assertRejected(
          () -> service.create(tving(command(RoomVisibility.PUBLIC, 23, 2301, 2303, null))),
          RoomErrorCode.EPISODE_RANGE_INVALID);

      verifyNoInteractions(redis, writer);
    }

    @Test
    @DisplayName("다른 요청이 잠금을 쥐고 있으면 room-creation-in-progress이고 남의 잠금은 풀지 않는다")
    void rejectsWhenLocked() {
      when(redis.tryCreateLock(eq(HOST), anyString(), any())).thenReturn(false);

      assertRejected(() -> service.create(a1Room()), RoomErrorCode.ROOM_CREATION_IN_PROGRESS);

      verify(redis, never()).releaseCreateLock(any(), any());
      verifyNoInteractions(writer);
    }

    @Test
    @DisplayName("방장 방 수 상한이면 RDS에 쓰지 않고 host-room-limit-reached이며 자기 잠금은 푼다")
    void rejectsAtHostLimit() {
      when(redis.tryCreateLock(eq(HOST), anyString(), any())).thenReturn(true);
      when(rows.countLiveHosted(HOST)).thenReturn(1L);

      assertRejected(() -> service.create(a1Room()), RoomErrorCode.HOST_ROOM_LIMIT_REACHED);

      verifyNoInteractions(writer);
      verify(redis).releaseCreateLock(eq(HOST), anyString());
    }

    @Test
    @DisplayName("RDS에 쓰고 Redis에 만든 뒤 사건을 내고 잠금을 풀며, 작품은 한 번만 묻는다")
    void createsInOrder() {
      when(redis.tryCreateLock(eq(HOST), anyString(), any())).thenReturn(true);
      when(rows.countLiveHosted(HOST)).thenReturn(0L);
      when(writer.insertPublicRoom(any(), any(), eq(HOST), eq(NOW), isNull()))
          .thenAnswer(
              invocation ->
                  new RoomWriter.Inserted(
                      Room.openPublic(
                          invocation.getArgument(0), invocation.getArgument(1), HOST, NOW),
                      null));

      service.create(a1Room());

      InOrder order = inOrder(redis, writer, events);
      order.verify(redis).tryCreateLock(eq(HOST), anyString(), any());
      order.verify(writer).insertPublicRoom(any(), any(), eq(HOST), eq(NOW), isNull());
      order.verify(redis).create(any(), any(), isNull());
      order.verify(events).publishEvent(any(RoomCreated.class));
      order.verify(redis).releaseCreateLock(eq(HOST), anyString());
      verify(catalog, times(1)).findSupportedTitle(17);
      verify(snapshots).open(any(), eq(HOST), eq(new FixedCatalogClient().findSupportedTitle(17)));
      verify(snapshots, never()).open(any(), any());
      verify(writer)
          .insertPublicRoom(
              any(),
              eq(new Room.RoomSpec("3기 정주행", 17, 4127, 4138, false)),
              eq(HOST),
              eq(NOW),
              isNull());
    }

    @Test
    @DisplayName("시스템 계정 명령이면 방 행 값·요약·생성 사건·생성 지표에 봇이 연 방을 참으로 싣는다")
    void marksBotRoom() {
      when(redis.tryCreateLock(eq(HOST), anyString(), any())).thenReturn(true);
      when(rows.countLiveHosted(HOST)).thenReturn(0L);
      when(writer.insertPublicRoom(any(), any(), eq(HOST), eq(NOW), isNull()))
          .thenAnswer(
              invocation ->
                  new RoomWriter.Inserted(
                      Room.openPublic(
                          invocation.getArgument(0), invocation.getArgument(1), HOST, NOW),
                      null));

      service.create(
          new CreateRoomCommand(
              HOST,
              "  3기 정주행  ",
              RoomVisibility.PUBLIC,
              17,
              4127,
              4138,
              null,
              new UsageContext(null, false, null, true)));

      verify(writer)
          .insertPublicRoom(
              any(),
              eq(new Room.RoomSpec("3기 정주행", 17, 4127, 4138, true)),
              eq(HOST),
              eq(NOW),
              isNull());
      ArgumentCaptor<RoomSummary> summary = ArgumentCaptor.forClass(RoomSummary.class);
      verify(redis).create(any(), summary.capture(), isNull());
      assertThat(summary.getValue().createdBySystem()).isTrue();
      ArgumentCaptor<RoomCreated> created = ArgumentCaptor.forClass(RoomCreated.class);
      verify(events).publishEvent(created.capture());
      assertThat(created.getValue().createdBySystem()).isTrue();
      assertThat(meters.find("yris.room.created").tag("bot_room", "true").counter().count())
          .isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("비번방 생성")
  class PrivateCreate {

    @BeforeEach
    void passModerationAndLock() {
      when(moderator.check(anyString())).thenReturn(Verdict.passed());
      when(redis.tryCreateLock(eq(HOST), anyString(), any())).thenReturn(true);
    }

    @Test
    @DisplayName("방장 방 수 검사를 지난 뒤에만 코드를 해시해 RDS와 Redis 생성에 넘긴다")
    void hashesAfterHostLimit() {
      when(rows.countLiveHosted(HOST)).thenReturn(0L);
      when(hasher.hash("Abc123")).thenReturn("hashed");
      when(writer.insertPrivateRoom(any(), any(), eq(HOST), eq(NOW), eq("hashed"), isNull()))
          .thenAnswer(
              invocation ->
                  new RoomWriter.Inserted(
                      Room.openPrivate(
                          invocation.getArgument(0),
                          invocation.getArgument(1),
                          HOST,
                          NOW,
                          "hashed"),
                      null));

      service.create(command(RoomVisibility.PRIVATE, 17, 4127, 4138, "Abc123"));

      InOrder order = inOrder(rows, hasher, writer, redis);
      order.verify(rows).countLiveHosted(HOST);
      order.verify(hasher).hash("Abc123");
      order
          .verify(writer)
          .insertPrivateRoom(any(), any(), eq(HOST), eq(NOW), eq("hashed"), isNull());
      order.verify(redis).create(any(), any(), eq("hashed"));
      verify(writer, never()).insertPublicRoom(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("방장 방 수 상한이면 코드를 해시하지 않는다")
    void skipsHashAtHostLimit() {
      when(rows.countLiveHosted(HOST)).thenReturn(1L);

      assertRejected(
          () -> service.create(command(RoomVisibility.PRIVATE, 17, 4127, 4138, "Abc123")),
          RoomErrorCode.HOST_ROOM_LIMIT_REACHED);

      verifyNoInteractions(hasher, writer);
    }
  }

  @Nested
  @DisplayName("입장")
  class Join {

    private static final JoinGate PUBLIC_GATE =
        new JoinGate(RoomStatus.LIVE, RoomVisibility.PUBLIC, null, false);

    @BeforeEach
    void openRoom() {
      when(redis.findState(ROOM)).thenReturn(Optional.of(openState(HOST, 0)));
    }

    @Test
    @DisplayName("형식이 틀린 방 ID는 Redis·RDS 없이 room-not-found다")
    void rejectsMalformedId() {
      assertRejected(
          () -> service.join("r_XYZ", GUEST, null, UsageContext.NONE, null),
          RoomErrorCode.ROOM_NOT_FOUND);

      verify(redis, never()).joinGate(any(), any());
      verify(redis, never()).findSummary(any());
      verifyNoInteractions(lookup);
      assertThat(joinCount("room-not-found", "false")).isEqualTo(1);
    }

    @Test
    @DisplayName("공개방 새 참여는 입장 사건을 한 번 낸다")
    void publishesForNewMember() {
      when(redis.joinGate(ROOM, GUEST)).thenReturn(Optional.of(PUBLIC_GATE));
      when(redis.join(ROOM, GUEST, NOW.toEpochMilli(), true)).thenReturn(JoinOutcome.NEW);

      service.join(ROOM, GUEST, null, UsageContext.NONE, null);

      verify(events, times(1)).publishEvent(new RoomJoined(ROOM, GUEST, NOW, false));
      verifyNoInteractions(lookup);
    }

    @Test
    @DisplayName("공개방 기존 참여자는 사건 없이 통과한다")
    void passesExistingMember() {
      when(redis.joinGate(ROOM, GUEST)).thenReturn(Optional.of(PUBLIC_GATE));
      when(redis.join(ROOM, GUEST, NOW.toEpochMilli(), true)).thenReturn(JoinOutcome.EXISTING);

      service.join(ROOM, GUEST, null, UsageContext.NONE, null);

      verifyNoInteractions(events);
    }

    @Test
    @DisplayName("공개방은 형식이 틀린 입장 코드도 보지 않고 새 참여 허용으로 입장한다")
    void ignoresCodeOnPublicRoom() {
      when(redis.joinGate(ROOM, GUEST)).thenReturn(Optional.of(PUBLIC_GATE));
      when(redis.join(ROOM, GUEST, NOW.toEpochMilli(), true)).thenReturn(JoinOutcome.NEW);

      service.join(ROOM, GUEST, "a b!", UsageContext.NONE, null);

      verify(redis, never()).reserveJoinAttempt(any(), any(), anyInt(), any());
      verifyNoInteractions(hasher);
    }

    @Test
    @DisplayName("공개방 강퇴자는 kicked이고 사건이 없다")
    void rejectsKickedOnPublicRoom() {
      when(redis.joinGate(ROOM, GUEST)).thenReturn(Optional.of(PUBLIC_GATE));
      when(redis.join(ROOM, GUEST, NOW.toEpochMilli(), true)).thenReturn(JoinOutcome.KICKED);

      assertRejected(
          () -> service.join(ROOM, GUEST, null, UsageContext.NONE, null), RoomErrorCode.KICKED);

      verifyNoInteractions(events);
    }

    @Test
    @DisplayName("Redis에 없는 방은 방 찾기가 비면 room-not-found다 — 입장 지표는 요약을 읽지 않고 bot_room=false다")
    void notFoundWhenLookupEmpty() {
      when(lookup.find(ROOM, "join")).thenReturn(Optional.empty());

      assertRejected(
          () -> service.join(ROOM, GUEST, null, UsageContext.NONE, null),
          RoomErrorCode.ROOM_NOT_FOUND);

      verify(redis, never()).findSummary(any());
      assertThat(joinCount("room-not-found", "false")).isEqualTo(1);
    }

    @Test
    @DisplayName("Redis에 없는 방이 끝난 방이면 room-ended다 — 입장 지표는 요약을 읽지 않고 bot_room=false다")
    void endedWhenLookupEnded() {
      when(lookup.find(ROOM, "join"))
          .thenReturn(Optional.of(new RoomView.Ended(endedRow("EMPTY_TIMEOUT"))));

      assertRejected(
          () -> service.join(ROOM, GUEST, null, UsageContext.NONE, null), RoomErrorCode.ROOM_ENDED);

      verify(redis, never()).findSummary(any());
      assertThat(joinCount("room-ended", "false")).isEqualTo(1);
    }

    @Test
    @DisplayName("봇이 연 방 요약이면 입장 지표는 bot_room=true이고, 입장 사건에는 입장한 계정의 시스템 표시를 싣는다")
    void tagsBotRoomFromSummary() {
      when(redis.joinGate(ROOM, GUEST)).thenReturn(Optional.of(PUBLIC_GATE));
      when(redis.join(ROOM, GUEST, NOW.toEpochMilli(), true)).thenReturn(JoinOutcome.NEW);
      when(redis.findSummary(ROOM)).thenReturn(Optional.of(summary(true)));

      service.join(ROOM, GUEST, null, new UsageContext(null, false, null, true), null);

      assertThat(joinCount("NEW", "true")).isEqualTo(1);
      verify(events).publishEvent(new RoomJoined(ROOM, GUEST, NOW, true));
    }

    @Test
    @DisplayName("비회원 입장이면 입장 알림·스냅샷보다 먼저 그 방 이름을 정하고, 새 이름은 새 참여일 때만 받게 한다(다시 들어오면 새 참여 아님)")
    void namesGuestBeforeNoticeAndSnapshot() {
      com.yris.cowatch.common.profile.DisplayName token =
          new com.yris.cowatch.common.profile.DisplayName(GUEST, "졸린고양이", "004213");
      when(redis.joinGate(ROOM, GUEST)).thenReturn(Optional.of(PUBLIC_GATE));
      when(redis.join(ROOM, GUEST, NOW.toEpochMilli(), true))
          .thenReturn(JoinOutcome.NEW, JoinOutcome.EXISTING);
      UsageContext guestUsage = new UsageContext(null, false, null, false, true);

      service.join(ROOM, GUEST, null, guestUsage, new GuestJoin(token, "203.0.113.7", "ko-KR"));
      service.join(ROOM, GUEST, null, guestUsage, new GuestJoin(token, "203.0.113.7", "ko-KR"));

      InOrder order = inOrder(naming, events, snapshots);
      order.verify(naming).assign(ROOM, token, "ko-KR", true);
      order.verify(events).publishEvent(any(RoomJoined.class));
      order.verify(snapshots).open(openState(HOST, 0), GUEST);
      order.verify(naming).assign(ROOM, token, "ko-KR", false);
    }

    @Test
    @DisplayName("회원 입장은 방 이름을 정하지 않는다")
    void memberJoinNamesNothing() {
      when(redis.joinGate(ROOM, GUEST)).thenReturn(Optional.of(PUBLIC_GATE));
      when(redis.join(ROOM, GUEST, NOW.toEpochMilli(), true)).thenReturn(JoinOutcome.NEW);

      service.join(ROOM, GUEST, null, UsageContext.NONE, null);

      verifyNoInteractions(naming);
    }

    @ParameterizedTest(name = "요약 읽기 {0}")
    @ValueSource(strings = {"빈 값", "예외"})
    @DisplayName(
        "FDH-336 케이스 32 — NEW 뒤 입장 지표의 요약 읽기가 비거나 실패하면 bot_room=false이고 응답 스냅샷은 그대로이며 예외가"
            + " 새지 않는다")
    void tagsFalseWhenSummaryUnread(String label) {
      when(redis.joinGate(ROOM, GUEST)).thenReturn(Optional.of(PUBLIC_GATE));
      when(redis.join(ROOM, GUEST, NOW.toEpochMilli(), true)).thenReturn(JoinOutcome.NEW);
      RoomSnapshot opened = mock(RoomSnapshot.class);
      when(snapshots.open(openState(HOST, 0), GUEST)).thenReturn(opened);
      if ("빈 값".equals(label)) {
        when(redis.findSummary(ROOM)).thenReturn(Optional.empty());
      } else {
        when(redis.findSummary(ROOM)).thenThrow(new QueryTimeoutException("redis timeout"));
      }

      assertThat(service.join(ROOM, GUEST, null, UsageContext.NONE, null)).isSameAs(opened);

      verify(redis).findSummary(ROOM);
      assertThat(joinCount("NEW", "false")).isEqualTo(1);
      assertThat(joinCount("NEW", "true")).isZero();
    }

    private double joinCount(String result, String botRoom) {
      var counter =
          meters.find("yris.room.join").tags("result", result, "bot_room", botRoom).counter();
      return counter == null ? 0 : counter.count();
    }

    private RoomSummary summary(boolean createdBySystem) {
      return new RoomSummary(
          ROOM, "3기 정주행", RoomVisibility.PUBLIC, null, null, null, HOST, NOW, createdBySystem);
    }

    @Test
    @DisplayName("Redis에 없는 열린 방은 되살린 뒤 입장 판정을 다시 읽는다")
    void readsGateAgainAfterRestore() {
      when(lookup.find(ROOM, "join"))
          .thenReturn(Optional.of(new RoomView.Open(openState(HOST, 0))));
      when(redis.joinGate(ROOM, GUEST)).thenReturn(Optional.empty(), Optional.of(PUBLIC_GATE));
      when(redis.join(ROOM, GUEST, NOW.toEpochMilli(), true)).thenReturn(JoinOutcome.NEW);

      service.join(ROOM, GUEST, null, UsageContext.NONE, null);

      verify(redis, times(2)).joinGate(ROOM, GUEST);
      verify(events).publishEvent(new RoomJoined(ROOM, GUEST, NOW, false));
    }

    @Test
    @DisplayName("입장 스크립트가 방 상태 없음이면 되살린 뒤 한 번 더 돌린다")
    void runsScriptAgainAfterRestore() {
      when(redis.joinGate(ROOM, GUEST)).thenReturn(Optional.of(PUBLIC_GATE));
      when(lookup.find(ROOM, "join"))
          .thenReturn(Optional.of(new RoomView.Open(openState(HOST, 0))));
      when(redis.join(ROOM, GUEST, NOW.toEpochMilli(), true))
          .thenReturn(JoinOutcome.MISSING, JoinOutcome.NEW);

      service.join(ROOM, GUEST, null, UsageContext.NONE, null);

      verify(redis, times(2)).join(ROOM, GUEST, NOW.toEpochMilli(), true);
    }

    @Test
    @DisplayName("되살린 직후 스크립트가 또 방 상태 없음이면 room-ended다")
    void endedRightAfterRestore() {
      when(redis.joinGate(ROOM, GUEST)).thenReturn(Optional.of(PUBLIC_GATE));
      when(lookup.find(ROOM, "join"))
          .thenReturn(Optional.of(new RoomView.Open(openState(HOST, 0))));
      when(redis.join(ROOM, GUEST, NOW.toEpochMilli(), true)).thenReturn(JoinOutcome.MISSING);

      assertRejected(
          () -> service.join(ROOM, GUEST, null, UsageContext.NONE, null), RoomErrorCode.ROOM_ENDED);
    }
  }

  @Nested
  @DisplayName("비번방 입장")
  class PrivateJoin {

    private static final String HASH = "hashed";
    private static final JoinGate GATE =
        new JoinGate(RoomStatus.LIVE, RoomVisibility.PRIVATE, HASH, false);

    @BeforeEach
    void openPrivateRoom() {
      when(redis.findState(ROOM)).thenReturn(Optional.of(openState(HOST, 0)));
      when(redis.joinGate(ROOM, GUEST)).thenReturn(Optional.of(GATE));
    }

    @Test
    @DisplayName("강퇴 set에 있으면 코드와 무관하게 kicked이고 시도 예약·대조가 없다")
    void rejectsKickedFirst() {
      when(redis.joinGate(ROOM, GUEST))
          .thenReturn(
              Optional.of(new JoinGate(RoomStatus.LIVE, RoomVisibility.PRIVATE, HASH, true)));

      assertRejected(
          () -> service.join(ROOM, GUEST, "482913", UsageContext.NONE, null), RoomErrorCode.KICKED);

      verify(redis, never()).reserveJoinAttempt(any(), any(), anyInt(), any());
      verifyNoInteractions(hasher);
    }

    @Test
    @DisplayName("코드가 없으면 새 참여 불허로 돌려 참여자는 통과하고 시도 예약이 없다")
    void passesMemberWithoutCode() {
      when(redis.join(ROOM, GUEST, NOW.toEpochMilli(), false)).thenReturn(JoinOutcome.EXISTING);

      service.join(ROOM, GUEST, null, UsageContext.NONE, null);

      verify(redis, never()).reserveJoinAttempt(any(), any(), anyInt(), any());
      verifyNoInteractions(events, hasher);
    }

    @Test
    @DisplayName("코드 없는 비참여자는 join-condition-failed다")
    void rejectsOutsiderWithoutCode() {
      when(redis.join(ROOM, GUEST, NOW.toEpochMilli(), false))
          .thenReturn(JoinOutcome.CODE_REQUIRED);

      assertRejected(
          () -> service.join(ROOM, GUEST, null, UsageContext.NONE, null),
          RoomErrorCode.JOIN_CONDITION_FAILED);
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"", "abc 12", "ab1"})
    @DisplayName("형식이 틀린 코드는 시도 예약 없이 invalid-request다")
    void rejectsMalformedCode(String code) {
      assertThatThrownBy(() -> service.join(ROOM, GUEST, code, UsageContext.NONE, null))
          .isInstanceOf(InvalidRequestException.class);

      verify(redis, never()).reserveJoinAttempt(any(), any(), anyInt(), any());
      verifyNoInteractions(hasher);
    }

    @Test
    @DisplayName("시도 한도에 닿아 있으면 대조 없이 429와 남은 창을 싣는다")
    void rejectsWhenAttemptsExceeded() {
      when(redis.reserveJoinAttempt(GUEST, null, 0, Duration.ZERO)).thenReturn(1_500L); // [비공개] 운영 값은 공개 저장소에서 제외

      assertThatThrownBy(() -> service.join(ROOM, GUEST, "482913", UsageContext.NONE, null))
          .isInstanceOfSatisfying(
              RoomAccessException.class,
              e -> {
                assertThat(e.errorCode()).isEqualTo(RoomErrorCode.JOIN_ATTEMPTS_EXCEEDED);
                assertThat(e.extensions()).containsEntry("retryAfterMs", 1_500L);
                assertThat(e.responseHeaders().getFirst("Retry-After")).isEqualTo("2");
              });
      verifyNoInteractions(hasher);
    }

    @Test
    @DisplayName("틀린 코드는 join-condition-failed이고 올린 시도를 되돌리지 않는다")
    void keepsAttemptOnWrongCode() {
      when(hasher.matches("wrong1", HASH)).thenReturn(false);

      assertRejected(
          () -> service.join(ROOM, GUEST, "wrong1", UsageContext.NONE, null),
          RoomErrorCode.JOIN_CONDITION_FAILED);

      verify(redis).reserveJoinAttempt(GUEST, null, 0, Duration.ZERO); // [비공개] 운영 값은 공개 저장소에서 제외
      verify(redis, never()).releaseJoinAttempt(any(), any());
    }

    @Test
    @DisplayName("맞는 코드는 예약 → 대조 → 되돌림 → 새 참여 허용 입장 순서다")
    void joinsInOrderOnRightCode() {
      when(hasher.matches("482913", HASH)).thenReturn(true);
      when(redis.join(ROOM, GUEST, NOW.toEpochMilli(), true)).thenReturn(JoinOutcome.NEW);

      service.join(ROOM, GUEST, "482913", UsageContext.NONE, null);

      InOrder order = inOrder(redis, hasher);
      order.verify(redis).reserveJoinAttempt(GUEST, null, 0, Duration.ZERO); // [비공개] 운영 값은 공개 저장소에서 제외
      order.verify(hasher).matches("482913", HASH);
      order.verify(redis).releaseJoinAttempt(GUEST, null);
      order.verify(redis).join(ROOM, GUEST, NOW.toEpochMilli(), true);
    }

    @Test
    @DisplayName("비회원이면 받은 접속 IP로 예약하고 되돌린다")
    void countsGuestIp() {
      when(hasher.matches("482913", HASH)).thenReturn(true);
      when(redis.join(ROOM, GUEST, NOW.toEpochMilli(), true)).thenReturn(JoinOutcome.NEW);

      service.join(
          ROOM,
          GUEST,
          "482913",
          UsageContext.NONE,
          new GuestJoin(
              new com.yris.cowatch.common.profile.DisplayName(GUEST, "졸린고양이", "004213"),
              "203.0.113.7",
              null));

      InOrder order = inOrder(redis);
      order.verify(redis).reserveJoinAttempt(GUEST, "203.0.113.7", 0, Duration.ZERO); // [비공개] 운영 값은 공개 저장소에서 제외
      order.verify(redis).releaseJoinAttempt(GUEST, "203.0.113.7");
    }

    @Test
    @DisplayName("대조 중 예외는 되돌리지 않고 그대로 던진다")
    void keepsAttemptWhenMatchingFails() {
      when(hasher.matches("482913", HASH)).thenThrow(new IllegalStateException("boom"));

      assertThatThrownBy(() -> service.join(ROOM, GUEST, "482913", UsageContext.NONE, null))
          .isInstanceOf(IllegalStateException.class);

      verify(redis, never()).releaseJoinAttempt(any(), any());
      verify(redis, never()).join(any(), any(), anyLong(), anyBoolean());
    }

    @Test
    @DisplayName("되돌림이 실패하면 입장 스크립트를 돌리지 않는다")
    void skipsJoinWhenReleaseFails() {
      when(hasher.matches("482913", HASH)).thenReturn(true);
      when(redis.releaseJoinAttempt(GUEST, null))
          .thenThrow(new QueryTimeoutException("redis down"));

      assertThatThrownBy(() -> service.join(ROOM, GUEST, "482913", UsageContext.NONE, null))
          .isInstanceOf(QueryTimeoutException.class);

      verify(redis, never()).join(any(), any(), anyLong(), anyBoolean());
    }
  }

  private static void assertRejected(ThrowingCallable call, RoomErrorCode expected) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            RoomAccessException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
  }
}
