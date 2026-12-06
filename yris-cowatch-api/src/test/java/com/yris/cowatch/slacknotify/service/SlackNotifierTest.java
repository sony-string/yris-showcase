package com.yris.cowatch.slacknotify.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpServer;
import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.event.RoomCreated;
import com.yris.cowatch.common.event.RoomEnded;
import com.yris.cowatch.common.event.RoomJoined;
import com.yris.cowatch.common.presence.PresenceQuery;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAnime;
import com.yris.cowatch.common.room.RoomBrief;
import com.yris.cowatch.common.room.RoomBriefs;
import com.yris.cowatch.common.room.RoomHost;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.slacknotify.entity.SlackNotifyConfig;
import com.yris.cowatch.slacknotify.repository.SlackNotifyConfigRepository;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

/** 같이보기 Slack 알림 — 스위치·알림별 메시지 모양·발송 실패. 웹훅은 로컬 HTTP 서버가 받고 RDS는 흉내 낸다. */
@ExtendWith(OutputCaptureExtension.class)
class SlackNotifierTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String ROOM = "r_0123456789abcdef0123456789abcdef";
  private static final RoomBrief BRIEF =
      new RoomBrief(
          "금요일 정주행",
          new AnimeTitle("진격의 거인", "Attack on Titan"),
          new EpisodeRef(11, 1, 3),
          RoomVisibility.PUBLIC);
  private static final String CHAT_LINE = "💬 채팅 · 금요일 정주행 · 진격의 거인 1기 3화 · `" + ROOM + "`";
  private static final UUID PERSON = UUID.fromString("00000000-0000-7000-8000-00000000000a");
  private static final UUID BOT = UUID.fromString("00000000-0000-7000-8000-00000000000b");

  private final RoomBriefs roomBriefs = mock(RoomBriefs.class);
  private final RoomAccess roomAccess = mock(RoomAccess.class);
  private final PresenceQuery presence = mock(PresenceQuery.class);
  private final SlackNotifyConfigRepository repository = mock(SlackNotifyConfigRepository.class);
  private final DataSource dataSource = mock(DataSource.class);
  private final MutableClock clock = new MutableClock(Instant.parse("2026-10-16T00:00:00Z"));

  private HttpServer server;
  private final AtomicInteger status = new AtomicInteger(200);
  private final BlockingQueue<String> received = new LinkedBlockingQueue<>();
  private SlackNotifier notifier;

  @BeforeEach
  void setUp() throws Exception {
    when(dataSource.getConnection()).thenReturn(mock(Connection.class));
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/hook",
        exchange -> {
          received.add(
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          exchange.sendResponseHeaders(status.get(), -1);
          exchange.close();
        });
    server.start();
    notifier = notifier("http://127.0.0.1:" + server.getAddress().getPort() + "/hook");
  }

  @AfterEach
  void tearDown() {
    notifier.shutdown();
    server.stop(0);
  }

  @Test
  @DisplayName("케이스 1 — 채팅이 켜져 있으면 방제·작품명·회차·roomId를 한 줄로 한 번 보낸다")
  void sendsChatLine() throws InterruptedException {
    givenSwitches(true, false, false);
    when(roomBriefs.find(ROOM)).thenReturn(Optional.of(BRIEF));

    notifier.messageStored(ROOM, false);

    assertThat(nextText()).isEqualTo(CHAT_LINE);
  }

  @Test
  @DisplayName("케이스 25 — 방 생성은 방제·작품·회차와 방 종류를 싣는다")
  void sendsCreatedLine() throws InterruptedException {
    givenSwitches(false, true, false);
    when(roomBriefs.find(ROOM)).thenReturn(Optional.of(BRIEF));

    notifier.onRoomCreated(new RoomCreated(snapshot("금요일 정주행"), Instant.EPOCH, false));

    assertThat(nextText()).isEqualTo("🆕 방 생성 · 금요일 정주행 · 진격의 거인 1기 3화 · 공개 · `" + ROOM + "`");
  }

  @Test
  @DisplayName("케이스 25 — 입장 코드 방이면 방 종류를 `입장 코드`로 싣는다")
  void marksPrivateRoom() {
    RoomBrief privateRoom =
        new RoomBrief("비밀 방", null, new EpisodeRef(1, null, 2), RoomVisibility.PRIVATE);

    assertThat(SlackNotifier.createdText(ROOM, Optional.of(privateRoom)))
        .isEqualTo("🆕 방 생성 · 비밀 방 · (작품명 없음) 2화 · 입장 코드 · `" + ROOM + "`");
  }

  @Test
  @DisplayName("케이스 26 — 방을 실제로 끝낸 종료 사건만 RDS 방 행의 방제·작품명과 사유로 보낸다")
  void sendsEndedLineOnlyWhenEndedNow() throws InterruptedException {
    givenSwitches(false, true, false);
    when(roomAccess.find(ROOM)).thenReturn(Optional.of(snapshot("금요일 정주행")));

    notifier.onRoomEnded(new RoomEnded(ROOM, "EMPTY_TIMEOUT", Instant.EPOCH, false, false));
    notifier.onRoomEnded(new RoomEnded(ROOM, "EMPTY_TIMEOUT", Instant.EPOCH, true, false));

    assertThat(nextText()).isEqualTo("🔚 방 종료 · 금요일 정주행 · 진격의 거인 · 빈 방 · `" + ROOM + "`");
    assertThat(received.poll(200, TimeUnit.MILLISECONDS)).isNull();
  }

  @Test
  @DisplayName("케이스 27 — 종료 사유는 회차 완료·빈 방으로 옮기고 그 밖의 값은 그대로 싣는다")
  void translatesEndReasons() {
    Optional<RoomSnapshot> none = Optional.empty();

    assertThat(SlackNotifier.endedText(ROOM, none, "EPISODE_COMPLETED"))
        .isEqualTo("🔚 방 종료 · (방 정보 없음) · 회차 완료 · `" + ROOM + "`");
    assertThat(SlackNotifier.endedText(ROOM, none, "EMPTY_TIMEOUT")).contains(" · 빈 방 · ");
    assertThat(SlackNotifier.endedText(ROOM, none, "RESET")).contains(" · RESET · ");
  }

  @Test
  @DisplayName("케이스 28 — 방 참여는 방 정보와 접속 수를 싣고 참여자는 싣지 않는다")
  void sendsJoinedLine() throws InterruptedException {
    givenSwitches(false, false, true);
    when(roomBriefs.find(ROOM)).thenReturn(Optional.of(BRIEF));
    when(presence.viewerCount(ROOM)).thenReturn(4);
    UUID user = UUID.randomUUID();

    notifier.onRoomJoined(new RoomJoined(ROOM, user, Instant.EPOCH, false));

    assertThat(nextText())
        .isEqualTo("👋 방 참여 · 금요일 정주행 · 진격의 거인 1기 3화 · 접속 4명 · `" + ROOM + "`")
        .doesNotContain(user.toString());
  }

  @Test
  @DisplayName("접속 수를 못 읽으면 그 칸을 빼고 보낸다")
  void omitsViewerCountWhenUnreadable() {
    assertThat(SlackNotifier.joinedText(ROOM, Optional.of(BRIEF), null))
        .isEqualTo("👋 방 참여 · 금요일 정주행 · 진격의 거인 1기 3화 · `" + ROOM + "`");
  }

  @Test
  @DisplayName("케이스 4 — 꺼진 알림은 방 정보를 읽지도 보내지도 않고, 켜진 알림만 보낸다")
  void sendsOnlyEnabledKinds() throws InterruptedException {
    givenSwitches(false, false, true);
    when(roomBriefs.find(ROOM)).thenReturn(Optional.of(BRIEF));

    notifier.messageStored(ROOM, false);
    notifier.onRoomCreated(new RoomCreated(snapshot("금요일 정주행"), Instant.EPOCH, false));
    notifier.onRoomJoined(new RoomJoined(ROOM, UUID.randomUUID(), Instant.EPOCH, false));

    assertThat(nextText()).startsWith("👋 방 참여 · ");
    assertThat(received.poll(200, TimeUnit.MILLISECONDS)).isNull();
    verify(roomBriefs, times(1)).find(ROOM);
  }

  @Test
  @DisplayName("케이스 5 — 웹훅 URL이 비면 스위치도 읽지 않고 대기열에 넣지 않는다")
  void skipsWithoutWebhook() {
    SlackNotifier silent = notifier(" ");
    try {
      silent.messageStored(ROOM, false);
      silent.onRoomJoined(new RoomJoined(ROOM, UUID.randomUUID(), Instant.EPOCH, false));

      verify(repository, after(200).never()).findById(any());
      verify(roomBriefs, never()).find(any());
    } finally {
      silent.shutdown();
    }
  }

  @Test
  @DisplayName("케이스 5 — 웹훅 URL이 http(s) 주소가 아니면 WARN을 남기고 보내지 않는다 — 기동은 막지 않는다")
  void disablesOnMalformedWebhook(CapturedOutput output) {
    SlackNotifier broken = notifier("hooks.slack.com/services/x y");
    try {
      broken.messageStored(ROOM, false);

      verify(repository, after(200).never()).findById(any());
      assertThat(output.getOut()).contains("notifications disabled");
    } finally {
      broken.shutdown();
    }
  }

  @Test
  @DisplayName("케이스 6 — 웹훅이 2xx가 아니면 다시 보내지 않고 WARN 한 줄을 남긴다")
  void logsFailureWithoutRetry(CapturedOutput output) {
    givenSwitches(true, false, false);
    when(roomBriefs.find(ROOM)).thenReturn(Optional.of(BRIEF));
    status.set(429);

    notifier.process(SlackNotifier.Kind.CHAT, ROOM, () -> CHAT_LINE);

    assertThat(received).hasSize(1);
    List<String> warns = output.getOut().lines().filter(l -> l.contains("WARN")).toList();
    // 실패하면 잡힌 WARN 줄을 메시지 첫 줄에 싣는다 — CI 로그는 메시지 첫 줄만 보여 준다.
    assertThat(warns)
        .as("WARN lines: %s", warns)
        .singleElement()
        .asString()
        .contains("cowatch slack notify failed");
  }

  @Test
  @DisplayName("종료가 끊은 발송은 실패 WARN을 남기지 않는다 — 다음 테스트의 출력에 섞이지도 않는다")
  void ignoresSendCutByShutdown(CapturedOutput output) throws Exception {
    CountDownLatch arrived = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    server.createContext(
        "/hang",
        exchange -> {
          arrived.countDown();
          try {
            release.await(5, TimeUnit.SECONDS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          exchange.close();
        });
    SlackNotifier hanging = notifier("http://127.0.0.1:" + server.getAddress().getPort() + "/hang");
    givenSwitches(true, false, false);
    // 발송 스레드 밖에서 보낸다 — 실행기 인터럽트 없이 HttpClient 종료만 발송을 끊게 한다.
    Thread sender =
        Thread.ofPlatform()
            .start(() -> hanging.process(SlackNotifier.Kind.CHAT, ROOM, () -> CHAT_LINE));
    try {
      assertThat(arrived.await(2, TimeUnit.SECONDS)).isTrue();

      hanging.shutdown();
      sender.join(2_000);

      assertThat(sender.isAlive()).isFalse();
      assertThat(output.getOut()).doesNotContain("cowatch slack notify failed");
    } finally {
      release.countDown();
    }
  }

  @Test
  @DisplayName("케이스 8 — 방 정보를 못 읽으면 roomId만으로 보낸다")
  void sendsRoomIdWhenLookupFails() throws InterruptedException {
    givenSwitches(true, false, false);
    when(roomBriefs.find(ROOM)).thenThrow(new IllegalStateException("redis down"));

    notifier.messageStored(ROOM, false);

    assertThat(nextText()).isEqualTo("💬 채팅 · (방 정보 없음) · `" + ROOM + "`");
  }

  /**
   * 봇이 한 일 거르기 — 표시 이름의 {@code FDH-336 케이스 n}은 {@code
   * yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md} §4 케이스 표 번호다. 판정 재료는 부르는 쪽이
   * 넘긴 값·사건 칸뿐이다.
   */
  @Nested
  @DisplayName("봇 구분")
  class BotDistinction {

    @Test
    @DisplayName("FDH-336 케이스 18 — 봇이 연 방의 생성은 보내지 않고 방 정보도 읽지 않으며, 사람이 연 방의 생성은 한 번 보낸다")
    void skipsCreatedBotRoom() throws InterruptedException {
      givenSwitches(false, true, false);
      when(roomBriefs.find(ROOM)).thenReturn(Optional.of(BRIEF));

      notifier.onRoomCreated(new RoomCreated(snapshot("시계 봇 방", BOT), Instant.EPOCH, true));
      notifier.onRoomCreated(new RoomCreated(snapshot("금요일 정주행", PERSON), Instant.EPOCH, false));

      // 발송 스레드 하나가 넣은 순서대로 처리한다 — 처음 받은 것이 사람이 연 방이면 앞의 것은 버려졌다.
      assertThat(nextText()).isEqualTo("🆕 방 생성 · 금요일 정주행 · 진격의 거인 1기 3화 · 공개 · `" + ROOM + "`");
      assertThat(received.poll(200, TimeUnit.MILLISECONDS)).isNull();
      verify(roomBriefs, times(1)).find(ROOM);
    }

    @Test
    @DisplayName("FDH-336 케이스 19 — 봇이 연 방의 종료는 보내지 않고 RDS 방 행도 읽지 않으며, 사람이 연 방의 종료는 한 번 보낸다")
    void skipsEndedBotRoom() throws InterruptedException {
      givenSwitches(false, true, false);
      when(roomAccess.find(ROOM)).thenReturn(Optional.of(snapshot("금요일 정주행", PERSON)));

      notifier.onRoomEnded(new RoomEnded(ROOM, "EPISODE_COMPLETED", Instant.EPOCH, true, true));
      notifier.onRoomEnded(new RoomEnded(ROOM, "EMPTY_TIMEOUT", Instant.EPOCH, true, false));

      assertThat(nextText()).isEqualTo("🔚 방 종료 · 금요일 정주행 · 진격의 거인 · 빈 방 · `" + ROOM + "`");
      assertThat(received.poll(200, TimeUnit.MILLISECONDS)).isNull();
      verify(roomAccess, times(1)).find(ROOM);
    }

    @Test
    @DisplayName("FDH-336 케이스 20 — 끝난 방 행의 마지막 방장이 회원이어도 봇이 연 방이면 종료를 보내지 않는다")
    void skipsEndOfHandedOverBotRoom() throws InterruptedException {
      givenSwitches(true, true, false);
      when(roomAccess.find(ROOM)).thenReturn(Optional.of(snapshot("시계 봇 방", PERSON)));
      when(roomBriefs.find(ROOM)).thenReturn(Optional.of(BRIEF));

      notifier.onRoomEnded(new RoomEnded(ROOM, "EMPTY_TIMEOUT", Instant.EPOCH, true, true));
      notifier.messageStored(ROOM, false);

      assertThat(nextText()).isEqualTo(CHAT_LINE);
      assertThat(received.poll(200, TimeUnit.MILLISECONDS)).isNull();
      verify(roomAccess, never()).find(any());
    }

    @Test
    @DisplayName("FDH-336 케이스 21 — 사람이 연 방은 끝난 방 행의 마지막 방장이 시스템 계정이어도 종료를 한 번 보낸다")
    void sendsEndOfMemberRoomHostedByBot() throws InterruptedException {
      givenSwitches(false, true, false);
      when(roomAccess.find(ROOM)).thenReturn(Optional.of(snapshot("사람 방", BOT)));

      notifier.onRoomEnded(new RoomEnded(ROOM, "EMPTY_TIMEOUT", Instant.EPOCH, true, false));

      assertThat(nextText()).isEqualTo("🔚 방 종료 · 사람 방 · 진격의 거인 · 빈 방 · `" + ROOM + "`");
      assertThat(received.poll(200, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    @DisplayName("FDH-336 케이스 22 — 시스템 계정의 참여는 보내지 않고, 회원의 참여는 봇을 포함한 접속 수(2명)로 한 번 보낸다")
    void skipsJoinBySystemAccount() throws InterruptedException {
      givenSwitches(false, false, true);
      when(roomBriefs.find(ROOM)).thenReturn(Optional.of(BRIEF));
      when(presence.viewerCount(ROOM)).thenReturn(2);

      notifier.onRoomJoined(new RoomJoined(ROOM, BOT, Instant.EPOCH, true));
      notifier.onRoomJoined(new RoomJoined(ROOM, PERSON, Instant.EPOCH, false));

      assertThat(nextText()).isEqualTo("👋 방 참여 · 금요일 정주행 · 진격의 거인 1기 3화 · 접속 2명 · `" + ROOM + "`");
      assertThat(received.poll(200, TimeUnit.MILLISECONDS)).isNull();
      verify(roomBriefs, times(1)).find(ROOM);
      verify(presence, times(1)).viewerCount(ROOM);
    }

    @Test
    @DisplayName("FDH-336 케이스 23 — 시스템 계정이 보낸 채팅은 보내지 않고, 회원의 채팅은 한 번 보낸다")
    void skipsChatBySystemAccount() throws InterruptedException {
      givenSwitches(true, false, false);
      when(roomBriefs.find(ROOM)).thenReturn(Optional.of(BRIEF));

      notifier.messageStored(ROOM, true);
      notifier.messageStored(ROOM, false);

      assertThat(nextText()).isEqualTo(CHAT_LINE);
      assertThat(received.poll(200, TimeUnit.MILLISECONDS)).isNull();
      verify(roomBriefs, times(1)).find(ROOM);
    }

    @Test
    @DisplayName("FDH-336 케이스 24 — 세 스위치가 꺼져 있으면 회원이 한 일도 보내지 않고 방 정보를 읽지 않는다")
    void readsNothingWhenSwitchesOff() {
      givenSwitches(false, false, false);

      sendMemberInputs();

      verify(repository, timeout(2_000)).findById(SlackNotifyConfig.ID);
      verify(roomBriefs, after(200).never()).find(any());
      verify(roomAccess, never()).find(any());
      verify(presence, never()).viewerCount(any());
      assertThat(received).isEmpty();
    }

    @Test
    @DisplayName("FDH-336 케이스 25 — 켜져 있으면 봇 입력 다섯·회원 입력 넷을 처리하는 동안 RDS는 스위치 행 한 번만 읽는다")
    void readsOnlySwitchRow() throws Exception {
      givenSwitches(true, true, true);
      when(roomBriefs.find(ROOM)).thenReturn(Optional.of(BRIEF));
      when(roomAccess.find(ROOM)).thenReturn(Optional.of(snapshot("금요일 정주행", PERSON)));
      when(presence.viewerCount(ROOM)).thenReturn(2);

      notifier.onRoomCreated(new RoomCreated(snapshot("시계 봇 방", BOT), Instant.EPOCH, true));
      notifier.onRoomEnded(new RoomEnded(ROOM, "EPISODE_COMPLETED", Instant.EPOCH, true, true));
      notifier.onRoomEnded(new RoomEnded(ROOM, "EMPTY_TIMEOUT", Instant.EPOCH, true, true));
      notifier.onRoomJoined(new RoomJoined(ROOM, BOT, Instant.EPOCH, true));
      notifier.messageStored(ROOM, true);
      sendMemberInputs();

      for (int i = 0; i < 4; i++) {
        assertThat(nextText()).doesNotContain("시계 봇 방");
      }
      assertThat(received.poll(200, TimeUnit.MILLISECONDS)).isNull();
      // 판정은 넘겨받은 값으로만 한다 — 스위치 행 말고는 커넥션을 잡지 않는다(마지막으로 읽은 지 1분이 안 됐다).
      verify(repository, times(1)).findById(SlackNotifyConfig.ID);
      verify(dataSource, times(1)).getConnection();
      verify(roomAccess, times(1)).find(ROOM);
    }

    /** 회원이 한 일 — 18~23의 거짓 입력 넷(생성·종료·참여·채팅). */
    private void sendMemberInputs() {
      notifier.onRoomCreated(new RoomCreated(snapshot("금요일 정주행", PERSON), Instant.EPOCH, false));
      notifier.onRoomEnded(new RoomEnded(ROOM, "EMPTY_TIMEOUT", Instant.EPOCH, true, false));
      notifier.onRoomJoined(new RoomJoined(ROOM, PERSON, Instant.EPOCH, false));
      notifier.messageStored(ROOM, false);
    }
  }

  @Nested
  @DisplayName("스위치")
  class Switch {

    @Test
    @DisplayName("케이스 10 — 마지막으로 읽은 지 1분이 지나야 다시 읽는다 — 켠 값은 그 뒤 알림부터 따른다")
    void rereadsAfterTtl() {
      givenSwitches(false, false, false);
      notifier.process(SlackNotifier.Kind.CHAT, ROOM, () -> CHAT_LINE);

      givenSwitches(true, false, false);
      clock.advance(SlackNotifier.SWITCH_TTL.minusSeconds(1));
      notifier.process(SlackNotifier.Kind.CHAT, ROOM, () -> CHAT_LINE);
      assertThat(received).isEmpty();

      clock.advance(Duration.ofSeconds(1));
      notifier.process(SlackNotifier.Kind.CHAT, ROOM, () -> CHAT_LINE);
      assertThat(received).hasSize(1);
    }

    @Test
    @DisplayName("케이스 11 — 다시 읽기가 실패하면 직전 값을 쓰고 WARN을 남긴다")
    void keepsLastValueWhenReadFails(CapturedOutput output) {
      givenSwitches(true, false, false);
      notifier.process(SlackNotifier.Kind.CHAT, ROOM, () -> CHAT_LINE);

      when(repository.findById(SlackNotifyConfig.ID))
          .thenThrow(new DataAccessResourceFailureException("rds down"));
      clock.advance(SlackNotifier.SWITCH_TTL);
      notifier.process(SlackNotifier.Kind.CHAT, ROOM, () -> CHAT_LINE);

      assertThat(received).hasSize(2);
      assertThat(output.getOut()).contains("cowatch slack notify switch read failed");
    }

    @Test
    @DisplayName("케이스 12 — 한 번도 읽지 못했으면 모두 꺼진 것으로 본다")
    void offUntilFirstRead() {
      when(repository.findById(SlackNotifyConfig.ID)).thenReturn(Optional.empty());

      notifier.process(SlackNotifier.Kind.JOIN, ROOM, () -> "x");

      assertThat(received).isEmpty();
    }
  }

  @Nested
  @DisplayName("메시지 모양")
  class Text {

    @Test
    @DisplayName("케이스 7 — 방제·작품명의 Slack 제어 문자를 바꿔 멘션·링크가 되지 않게 한다")
    void escapesControlCharacters() {
      RoomBrief brief =
          new RoomBrief(
              "<!channel> & 1",
              new AnimeTitle("<b>", null),
              new EpisodeRef(1, 1, 1),
              RoomVisibility.PUBLIC);

      assertThat(SlackNotifier.chatText(ROOM, Optional.of(brief)))
          .isEqualTo("💬 채팅 · &lt;!channel&gt; &amp; 1 · &lt;b&gt; 1기 1화 · `" + ROOM + "`");
    }

    @Test
    @DisplayName("케이스 9 — 시즌이 없으면 화만, 한국어 작품명이 없으면 영어 작품명을 쓴다")
    void omitsMissingSeason() {
      RoomBrief brief =
          new RoomBrief(
              "영화 보기", new AnimeTitle(null, "Your Name"), new EpisodeRef(1, null, 1), null);

      assertThat(SlackNotifier.chatText(ROOM, Optional.of(brief)))
          .isEqualTo("💬 채팅 · 영화 보기 · Your Name 1화 · `" + ROOM + "`");
    }

    @Test
    @DisplayName("케이스 9 — 작품명이 없으면 그 자리를 표시하고, 회차가 없으면 회차를 뺀다")
    void marksMissingAnime() {
      RoomBrief brief = new RoomBrief("방", null, null, null);

      assertThat(SlackNotifier.chatText(ROOM, Optional.of(brief)))
          .isEqualTo("💬 채팅 · 방 · (작품명 없음) · `" + ROOM + "`");
    }
  }

  private static RoomSnapshot snapshot(String title) {
    return snapshot(title, null);
  }

  private static RoomSnapshot snapshot(String title, UUID host) {
    return new RoomSnapshot(
        ROOM,
        title,
        null,
        RoomVisibility.PUBLIC,
        new RoomAnime(17, 9L, new AnimeTitle("진격의 거인", "Attack on Titan"), null, null),
        null,
        host == null ? null : new RoomHost(host, null, null),
        0,
        0,
        null,
        Instant.EPOCH,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  private String nextText() throws InterruptedException {
    String body = received.poll(2, TimeUnit.SECONDS);
    assertThat(body).isNotNull();
    return JSON.readTree(body).get("text").asString();
  }

  private SlackNotifier notifier(String webhookUrl) {
    return new SlackNotifier(
        webhookUrl,
        roomBriefs,
        roomAccess,
        presence,
        repository,
        mock(PlatformTransactionManager.class),
        dataSource,
        JSON,
        clock);
  }

  private void givenSwitches(boolean chat, boolean room, boolean join) {
    SlackNotifyConfig config = mock(SlackNotifyConfig.class);
    when(config.isChatEnabled()).thenReturn(chat);
    when(config.isRoomEnabled()).thenReturn(room);
    when(config.isJoinEnabled()).thenReturn(join);
    when(repository.findById(SlackNotifyConfig.ID)).thenReturn(Optional.of(config));
  }

  private static final class MutableClock extends Clock {

    private Instant now;

    MutableClock(Instant now) {
      this.now = now;
    }

    void advance(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
