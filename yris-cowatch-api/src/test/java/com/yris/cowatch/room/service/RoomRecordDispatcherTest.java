package com.yris.cowatch.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.record.RoomRecord;
import com.yris.cowatch.common.record.RoomRecordWriter;
import com.yris.cowatch.room.repository.RecordPendingRepository;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 기록 경로의 수명 — 멈췄다 다시 켜기, 멈춘 동안의 제출·반영, 주기 반영 스레드. */
class RoomRecordDispatcherTest {

  /**
   * 시험용 기록.
   *
   * @param note 구분용 문자열
   */
  record NoteRecord(String note) implements RoomRecord {}

  private final List<String> written = new CopyOnWriteArrayList<>();
  private final RecordPendingRepository pending = mock(RecordPendingRepository.class);
  private RoomRecordDispatcher dispatcher;

  private RoomRecordDispatcher dispatcher(Duration flushInterval) {
    return dispatcher(flushInterval, written::add);
  }

  private RoomRecordDispatcher dispatcher(Duration flushInterval, Consumer<String> onWrite) {
    RoomRecordWriter<NoteRecord> writer =
        new RoomRecordWriter<>() {
          @Override
          public String type() {
            return "NOTE";
          }

          @Override
          public Class<NoteRecord> recordType() {
            return NoteRecord.class;
          }

          @Override
          public void write(NoteRecord record) {
            onWrite.accept(record.note());
          }
        };
    RoomProperties properties =
        new RoomProperties(
            1,
            50,
            Duration.ofSeconds(10),
            Duration.ofHours(24),
            new RoomProperties.Record(
                List.of(Duration.ofMillis(10)),
                flushInterval,
                1,
                10,
                Duration.ofSeconds(60),
                Duration.ofSeconds(2)),
            new RoomProperties.JoinAttempts(0, Duration.ZERO)); // [비공개] 운영 값은 공개 저장소에서 제외
    dispatcher =
        new RoomRecordDispatcher(
            List.of(writer),
            pending,
            JsonMapper.builder().build(),
            properties,
            new SimpleMeterRegistry());
    return dispatcher;
  }

  @AfterEach
  void stopDispatcher() {
    if (dispatcher != null && dispatcher.isRunning()) {
      dispatcher.stop();
    }
  }

  @Test
  @DisplayName("멈췄다 다시 켜면 새 실행기로 기록을 쓴다")
  void restartsAfterStop() {
    RoomRecordDispatcher dispatcher = dispatcher(Duration.ofHours(1));
    dispatcher.start();
    dispatcher.submit(new NoteRecord("first"));
    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> written.contains("first"));

    dispatcher.stop();
    dispatcher.start();
    dispatcher.submit(new NoteRecord("second"));

    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> written.contains("second"));
    verify(pending, never()).push(anyString());
  }

  @Test
  @DisplayName("멈출 때 넘길 기록이 없으면 드레인 WARN을 남기지 않는다")
  void staysQuietWhenNothingHandedOver() {
    RoomRecordDispatcher dispatcher = dispatcher(Duration.ofHours(1));
    dispatcher.start();
    dispatcher.submit(new NoteRecord("done"));
    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> written.contains("done"));

    try (CapturedLogs logs = CapturedLogs.of(RoomRecordDispatcher.class)) {
      dispatcher.stop();

      assertThat(logs.events()).noneMatch(event -> event.message().equals("room.record.drain"));
    }
  }

  @Test
  @DisplayName("멈춘 동안 제출된 기록은 쓰지 않고 보류 목록에 넣는다")
  void parksWhileStopped() {
    RoomRecordDispatcher dispatcher = dispatcher(Duration.ofHours(1));
    dispatcher.start();
    dispatcher.stop();

    dispatcher.submit(new NoteRecord("late"));

    verify(pending).push("{\"type\":\"NOTE\",\"note\":\"late\"}");
    assertThat(written).isEmpty();
  }

  @Test
  @DisplayName("멈춘 동안의 반영 호출은 보류 목록을 건드리지 않는다")
  void flushDoesNothingWhileStopped() {
    RoomRecordDispatcher dispatcher = dispatcher(Duration.ofHours(1));
    dispatcher.start();
    dispatcher.stop();
    clearInvocations(pending);

    dispatcher.flushPending();

    verifyNoInteractions(pending);
  }

  @Test
  @DisplayName("반영을 멈춰 둔 동안 다른 스레드(주기 반영)의 반영 호출은 보류 목록을 건드리지 않는다")
  void flushSkipsWhilePaused() {
    RoomRecordDispatcher dispatcher = dispatcher(Duration.ofHours(1));
    dispatcher.start();
    clearInvocations(pending);

    dispatcher.runWithFlushPaused(
        () -> CompletableFuture.runAsync(dispatcher::flushPending).join());

    verifyNoInteractions(pending);
  }

  @Test
  @DisplayName("반영을 멈춰 둔 스레드 자신의 반영 호출도 보류 목록을 건드리지 않는다")
  void flushSkipsOnPausingThread() {
    RoomRecordDispatcher dispatcher = dispatcher(Duration.ofHours(1));
    dispatcher.start();
    clearInvocations(pending);

    dispatcher.runWithFlushPaused(dispatcher::flushPending);

    verifyNoInteractions(pending);
  }

  @Test
  @DisplayName("쓰는 중인 기록이 있으면 짧은 한도의 실행기 대기는 false다")
  void awaitIdleTimesOutWhileWriting() throws InterruptedException {
    CountDownLatch writing = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    RoomRecordDispatcher dispatcher =
        dispatcher(Duration.ofHours(1), note -> block(writing, release));
    dispatcher.start();
    dispatcher.submit(new NoteRecord("slow"));
    assertThat(writing.await(5, TimeUnit.SECONDS)).isTrue();

    try {
      assertThat(dispatcher.awaitIdle(Duration.ofMillis(100))).isFalse();
    } finally {
      release.countDown();
    }
  }

  private static void block(CountDownLatch writing, CountDownLatch release) {
    writing.countDown();
    try {
      release.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  @Test
  @DisplayName("보류 항목 지우기는 JSON이 아니거나 roomId가 없는 항목을 건너뛰고 지정한 방의 항목만 지운다")
  void discardSkipsUnreadableItems() {
    List<String> items =
        List.of(
            "not json",
            "42",
            "{\"type\":\"NOTE\",\"note\":\"x\"}",
            "{\"type\":\"KICK\",\"roomId\":\"r_1\"}",
            "{\"type\":\"KICK\",\"roomId\":\"r_2\"}");
    when(pending.length()).thenReturn(5L);
    when(pending.peek(5L)).thenReturn(items);
    RoomRecordDispatcher dispatcher = dispatcher(Duration.ofHours(1));

    int discarded = dispatcher.discardPending(List.of("r_1"));

    assertThat(discarded).isEqualTo(1);
    verify(pending).remove(items.get(3));
    verify(pending, times(1)).remove(anyString());
  }

  @Test
  @DisplayName("주기 반영은 공용 스케줄러가 아니라 이 빈의 전용 스레드에서 돈다")
  void flushesOnOwnThread() {
    List<String> threads = new CopyOnWriteArrayList<>();
    when(pending.length())
        .thenAnswer(
            invocation -> {
              threads.add(Thread.currentThread().getName());
              return 0L;
            });
    RoomRecordDispatcher dispatcher = dispatcher(Duration.ofMillis(20));

    dispatcher.start();

    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> threads.size() >= 2);
    assertThat(threads).containsOnly("room-record-flush");
  }

  @Test
  @DisplayName("반영 회차 도중 멈추면 다음 항목 앞에서 멈추고 남은 항목은 목록에 둔다")
  void stopsRoundWhenStopped() {
    List<String> items =
        List.of(
            "{\"type\":\"NOTE\",\"note\":\"a\"}",
            "{\"type\":\"NOTE\",\"note\":\"b\"}",
            "{\"type\":\"NOTE\",\"note\":\"c\"}");
    when(pending.length()).thenReturn(3L);
    when(pending.peek(3L)).thenReturn(items);
    RoomRecordDispatcher dispatcher = dispatcher(Duration.ofHours(1), this::stopOnFirstWrite);
    dispatcher.start();

    dispatcher.flushPending();

    assertThat(written).containsExactly("a");
    verify(pending).remove(items.getFirst());
    verify(pending, never()).remove(items.get(1));
    verify(pending, never()).remove(items.get(2));
  }

  private void stopOnFirstWrite(String note) {
    written.add(note);
    dispatcher.stop();
  }

  @Test
  @DisplayName("주기 반영에서 오류(Error)가 새도 다음 회차가 돈다")
  void keepsFlushingAfterError() {
    AtomicInteger calls = new AtomicInteger();
    when(pending.length())
        .thenAnswer(
            invocation -> {
              if (calls.incrementAndGet() == 1) {
                throw new NoClassDefFoundError("boom");
              }
              return 0L;
            });
    RoomRecordDispatcher dispatcher = dispatcher(Duration.ofMillis(20));

    dispatcher.start();

    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> calls.get() >= 3);
  }

  @Test
  @DisplayName("멈추면 주기 반영도 멈춘다")
  void stopsPeriodicFlush() throws InterruptedException {
    RoomRecordDispatcher dispatcher = dispatcher(Duration.ofMillis(20));
    dispatcher.start();
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> verify(pending, atLeastOnce()).length());

    dispatcher.stop();
    clearInvocations(pending);
    Thread.sleep(200);

    verifyNoInteractions(pending);
  }
}
