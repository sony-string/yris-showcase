package com.yris.cowatch.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.Mockito.mock;

import com.yris.cowatch.common.asset.AssetProperties;
import com.yris.cowatch.common.asset.AssetUrlFactory;
import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.Episode;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.catalog.Season;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.schedule.dto.interdomain.command.CancelScheduleSlotCommand;
import com.yris.cowatch.schedule.dto.interdomain.command.CreateScheduleSlotCommand;
import com.yris.cowatch.schedule.dto.interdomain.result.ScheduleLinkResult;
import com.yris.cowatch.schedule.dto.interdomain.result.ScheduleSlotResult;
import com.yris.cowatch.schedule.repository.ScheduleSlotRepository;
import com.yris.cowatch.schedule.repository.ScheduleSlotRow;
import com.yris.cowatch.schedule.repository.SlotInsertOutcome;
import com.yris.cowatch.schedule.service.ScheduleErrorCode;
import com.yris.cowatch.schedule.service.ScheduleException;
import com.yris.cowatch.schedule.service.ScheduleProperties;
import com.yris.cowatch.schedule.service.ScheduleRoomLinker;
import com.yris.cowatch.schedule.service.ScheduleService;
import com.yris.cowatch.testsupport.PostgresDataJpaTest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 동시에 들어온 편성 — 미리 확인을 함께 지나친 두 요청도 DB 제약이 하나만 들이고, 진 쪽은 같은 슬러그(겹침 {@code slot-overlap}·회원 주 한도
 * {@code slot-limit})로 답한다. 회원 취소와 봇 잇기가 같은 편성에 겹치면 편성 행 잠금으로 하나만 이긴다. 취소된 편성은 겹침·주 한도에 들지 않는다.
 *
 * <p>쓰기가 자동 커밋이고 연결이 여럿이라 공유 {@code yris_cowatch}가 아니라 새 DB에서 돈다. 이긴 쪽 트랜잭션을 열어 둔 채 진 쪽이 제약에서 기다리는
 * 모양을 직접 만든다.
 */
@PostgresDataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ScheduleSlotConcurrencyTest {

  /** 2026-10-28(수) 12:10 KST. */
  private static final Instant NOW = Instant.parse("2026-10-28T03:10:00Z");

  private static final Instant WEEK = Instant.parse("2026-10-25T15:00:00Z");

  /** 수 21:00 KST. */
  private static final Instant NINE_PM = Instant.parse("2026-10-28T12:00:00Z");

  private static final int RUNTIME_SEC = 1500;

  private static final ScheduleProperties PROPERTIES =
      new ScheduleProperties(
          Duration.ofMinutes(5), Duration.ofMinutes(65), Duration.ofHours(1), Duration.ofHours(3));

  /** 봇 잇기 창은 열렸고(시작 − 1시간 5분 뒤) 취소 마감 전(시작 − 1시간 전) — 수 21:00 KST 편성에서 둘이 겹치는 시각. */
  private static final Instant BOTH_OPEN = NINE_PM.minus(Duration.ofMinutes(62));

  @Value("${spring.datasource.url}")
  private String sharedUrl;

  @Value("${spring.datasource.username}")
  private String superuserName;

  @Value("${spring.datasource.password}")
  private String superuserPassword;

  @Autowired private DataSource sharedDataSource;

  private FreshDatabase db;
  private DataSource dataSource;
  private ScheduleSlotRepository repository;
  private long title;
  private long episode;
  private ExecutorService executor;

  @BeforeEach
  void setUp() {
    db = new FreshDatabase("schedule_slot_concurrency", sharedUrl, sharedDataSource);
    db.create();
    assertThat(db.migrate(superuserName, superuserPassword).success).isTrue();
    dataSource = db.dataSource(superuserName, superuserPassword);
    JdbcClient jdbc = JdbcClient.create(dataSource);
    repository = new ScheduleSlotRepository(jdbc);
    title =
        jdbc.sql("INSERT INTO cowatch_title (tmdb_id) VALUES (1) RETURNING id")
            .query(Long.class)
            .single();
    episode =
        jdbc.sql(
                """
                INSERT INTO cowatch_episode (cowatch_title_id, season_number, episode_number,
                                             cumulative_number, tmdb_season_number,
                                             tmdb_episode_number, auto_season_number,
                                             auto_episode_number)
                VALUES (?, 1, 1, 1, 1, 1, 1, 1) RETURNING id
                """)
            .param(title)
            .query(Long.class)
            .single();
    executor = Executors.newFixedThreadPool(2);
  }

  @AfterEach
  void tearDown() {
    executor.shutdownNow();
    db.drop();
  }

  private ScheduleSlotRow row(UUID scheduledBy, Instant startsAt, long runtimeSec) {
    return new ScheduleSlotRow(
        UUID.randomUUID(),
        WEEK,
        startsAt,
        startsAt.plusSeconds(runtimeSec),
        title,
        episode,
        episode,
        scheduledBy,
        null,
        null);
  }

  @Test
  @DisplayName("이미 들어간 편성과 겹치면 OVERLAP, 같은 회원·같은 주면 MEMBER_WEEK_TAKEN으로 돌려준다")
  void mapsCommittedViolations() {
    UUID member = UUID.randomUUID();
    assertThat(repository.insert(row(member, NINE_PM, 3600), NOW))
        .isEqualTo(SlotInsertOutcome.INSERTED);

    assertThat(repository.insert(row(UUID.randomUUID(), NINE_PM.plusSeconds(1800), 3600), NOW))
        .isEqualTo(SlotInsertOutcome.OVERLAP);
    assertThat(repository.insert(row(member, NINE_PM.plusSeconds(86_400), 3600), NOW))
        .isEqualTo(SlotInsertOutcome.MEMBER_WEEK_TAKEN);
    assertThat(repository.insert(row(null, NINE_PM.plusSeconds(3600), 3600), NOW))
        .as("맞닿은 운영 편성")
        .isEqualTo(SlotInsertOutcome.INSERTED);
  }

  @Test
  @DisplayName("겹치는 편성을 넣는 트랜잭션이 커밋 전이면 뒤 요청은 제약에서 기다렸다가, 앞 요청이 커밋하면 OVERLAP이 된다")
  void waitsForCompetingInsertThenReportsOverlap() throws Exception {
    assertThat(
            raceAgainstOpenInsert(
                row(UUID.randomUUID(), NINE_PM, 3600),
                row(UUID.randomUUID(), NINE_PM.plusSeconds(1800), 3600)))
        .isEqualTo(SlotInsertOutcome.OVERLAP);
    assertThat(count()).isEqualTo(1);
  }

  @Test
  @DisplayName("같은 회원의 같은 주 편성을 넣는 트랜잭션이 커밋 전이면 뒤 요청은 기다렸다가 MEMBER_WEEK_TAKEN이 된다")
  void waitsForCompetingInsertThenReportsMemberWeek() throws Exception {
    UUID member = UUID.randomUUID();
    assertThat(
            raceAgainstOpenInsert(
                row(member, NINE_PM, 3600), row(member, NINE_PM.plusSeconds(86_400), 3600)))
        .isEqualTo(SlotInsertOutcome.MEMBER_WEEK_TAKEN);
    assertThat(count()).isEqualTo(1);
  }

  @Test
  @DisplayName("겹치는 두 넣기 요청이 동시에 오면 하나만 편성이 되고 다른 하나는 slot-overlap이다")
  void concurrentCreatesLeaveOneSlot() throws Exception {
    ScheduleService service = serviceAt(NOW);
    // 여러 판을 돌려 미리 확인을 함께 지나치는 판이 나오게 한다. 판마다 결과는 같아야 한다.
    for (int round = 0; round < 8; round++) {
      Instant startsAt = NINE_PM.plus(Duration.ofHours(round * 2L));
      CyclicBarrier start = new CyclicBarrier(2);
      List<CompletableFuture<Object>> calls = new ArrayList<>();
      for (int caller = 0; caller < 2; caller++) {
        CreateScheduleSlotCommand command =
            new CreateScheduleSlotCommand(
                UUID.randomUUID(),
                title,
                episode,
                episode,
                startsAt.plusSeconds(caller * 1800L),
                UsageContext.NONE);
        calls.add(
            CompletableFuture.supplyAsync(
                () -> {
                  try {
                    start.await(5, TimeUnit.SECONDS);
                    return service.create(command);
                  } catch (ScheduleException e) {
                    return e;
                  } catch (Exception e) {
                    throw new IllegalStateException(e);
                  }
                },
                executor));
      }
      List<Object> outcomes = new ArrayList<>();
      for (CompletableFuture<Object> call : calls) {
        outcomes.add(call.get(10, TimeUnit.SECONDS));
      }

      assertThat(outcomes).filteredOn(ScheduleSlotResult.class::isInstance).hasSize(1);
      assertThat(outcomes)
          .filteredOn(ScheduleException.class::isInstance)
          .singleElement()
          .satisfies(
              e ->
                  assertThat(((ScheduleException) e).errorCode())
                      .isEqualTo(ScheduleErrorCode.SLOT_OVERLAP));
    }
    assertThat(count()).isEqualTo(8);
  }

  @Test
  @DisplayName("겹치는 편성이 취소되면 같은 시간에 새 편성이 들어간다 — 취소된 편성은 겹침 확인·배제 제약 모두에서 빠진다")
  void insertsOverCancelledSlot() {
    ScheduleSlotRow first = row(UUID.randomUUID(), NINE_PM, 3600);
    assertThat(repository.insert(first, NOW)).isEqualTo(SlotInsertOutcome.INSERTED);
    assertThat(repository.cancel(first.id(), NOW)).isEqualTo(1);

    assertThat(repository.overlaps(NINE_PM, NINE_PM.plusSeconds(3600))).isFalse();
    assertThat(repository.insert(row(UUID.randomUUID(), NINE_PM.plusSeconds(1800), 3600), NOW))
        .isEqualTo(SlotInsertOutcome.INSERTED);
    assertThat(count()).isEqualTo(2);
  }

  @Test
  @DisplayName("회원이 편성을 취소하면 같은 주에 다시 편성할 수 있다 — 취소 전에는 slot-limit")
  void recreatesAfterCancelInSameWeek() {
    ScheduleService service = serviceAt(NOW);
    UUID member = UUID.randomUUID();
    ScheduleSlotResult first = service.create(createCommand(member, NINE_PM));
    assertThatRejected(
        () -> service.create(createCommand(member, NINE_PM.plusSeconds(86_400))),
        ScheduleErrorCode.SLOT_LIMIT);

    service.cancel(
        new CancelScheduleSlotCommand(member, first.slotId().toString(), UsageContext.NONE));

    ScheduleSlotResult again = service.create(createCommand(member, NINE_PM.plusSeconds(86_400)));
    assertThat(again.slotId()).isNotEqualTo(first.slotId());
    assertThat(service.create(createCommand(UUID.randomUUID(), NINE_PM)).startsAt())
        .as("취소한 시간도 다른 회원이 쓸 수 있다")
        .isEqualTo(NINE_PM);
  }

  @Test
  @DisplayName("봇 잇기가 먼저 편성 행을 잠그면 취소는 기다렸다가, 잇기가 커밋한 뒤 409 slot-cancel-closed다")
  void cancelWaitingOnLinkIsClosed() throws Exception {
    UUID member = UUID.randomUUID();
    ScheduleSlotRow slot = row(member, NINE_PM, 3600);
    assertThat(repository.insert(slot, NOW)).isEqualTo(SlotInsertOutcome.INSERTED);
    UUID room = UUID.randomUUID();

    Object loser =
        raceHoldingFirst(
            () ->
                linkerAt(BOTH_OPEN)
                    .link(slot.id().toString(), title, episode, episode, OttProvider.NETFLIX, room),
            () -> {
              serviceAt(BOTH_OPEN)
                  .cancel(
                      new CancelScheduleSlotCommand(
                          member, slot.id().toString(), UsageContext.NONE));
              return "cancelled";
            });

    assertThat(loser)
        .isInstanceOfSatisfying(
            ScheduleException.class,
            e -> assertThat(e.errorCode()).isEqualTo(ScheduleErrorCode.SLOT_CANCEL_CLOSED));
    assertThat(roomOf(slot.id())).isEqualTo(room);
    assertThat(cancelled(slot.id())).isFalse();
  }

  @Test
  @DisplayName("취소가 먼저 편성 행을 잠그면 봇 잇기는 기다렸다가, 취소가 커밋한 뒤 404 schedule-slot-not-found다")
  void linkWaitingOnCancelIsNotFound() throws Exception {
    UUID member = UUID.randomUUID();
    ScheduleSlotRow slot = row(member, NINE_PM, 3600);
    assertThat(repository.insert(slot, NOW)).isEqualTo(SlotInsertOutcome.INSERTED);

    Object loser =
        raceHoldingFirst(
            () -> {
              serviceAt(BOTH_OPEN)
                  .cancel(
                      new CancelScheduleSlotCommand(
                          member, slot.id().toString(), UsageContext.NONE));
              return null;
            },
            () ->
                linkerAt(BOTH_OPEN)
                    .link(
                        slot.id().toString(),
                        title,
                        episode,
                        episode,
                        OttProvider.NETFLIX,
                        UUID.randomUUID()));

    assertThat(loser)
        .isInstanceOfSatisfying(
            ScheduleException.class,
            e -> assertThat(e.errorCode()).isEqualTo(ScheduleErrorCode.SCHEDULE_SLOT_NOT_FOUND));
    assertThat(roomOf(slot.id())).isNull();
    assertThat(cancelled(slot.id())).isTrue();
  }

  @Test
  @DisplayName("취소와 봇 잇기가 동시에 오면 판마다 하나만 이긴다 — 취소 성공·잇기 404, 또는 잇기 성공·취소 409")
  void concurrentCancelAndLinkLeaveOneWinner() throws Exception {
    for (int round = 0; round < 8; round++) {
      UUID member = UUID.randomUUID();
      ScheduleSlotRow slot = row(member, NINE_PM.plus(Duration.ofHours(round * 2L)), 3600);
      assertThat(repository.insert(slot, NOW)).isEqualTo(SlotInsertOutcome.INSERTED);
      Instant now = slot.startsAt().minus(Duration.ofMinutes(62));
      UUID room = UUID.randomUUID();
      CyclicBarrier start = new CyclicBarrier(2);

      CompletableFuture<Object> cancel =
          inTransaction(
              start,
              () -> {
                serviceAt(now)
                    .cancel(
                        new CancelScheduleSlotCommand(
                            member, slot.id().toString(), UsageContext.NONE));
                return "cancelled";
              });
      CompletableFuture<Object> link =
          inTransaction(
              start,
              () ->
                  linkerAt(now)
                      .link(
                          slot.id().toString(),
                          title,
                          episode,
                          episode,
                          OttProvider.NETFLIX,
                          room));
      Object cancelOutcome = cancel.get(10, TimeUnit.SECONDS);
      Object linkOutcome = link.get(10, TimeUnit.SECONDS);

      if ("cancelled".equals(cancelOutcome)) {
        assertThat(linkOutcome)
            .isInstanceOfSatisfying(
                ScheduleException.class,
                e ->
                    assertThat(e.errorCode()).isEqualTo(ScheduleErrorCode.SCHEDULE_SLOT_NOT_FOUND));
        assertThat(cancelled(slot.id())).isTrue();
        assertThat(roomOf(slot.id())).isNull();
      } else {
        assertThat(linkOutcome).isInstanceOf(ScheduleLinkResult.class);
        assertThat(cancelOutcome)
            .isInstanceOfSatisfying(
                ScheduleException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ScheduleErrorCode.SLOT_CANCEL_CLOSED));
        assertThat(cancelled(slot.id())).isFalse();
        assertThat(roomOf(slot.id())).isEqualTo(room);
      }
    }
  }

  private ScheduleService serviceAt(Instant now) {
    return new ScheduleService(
        repository,
        id -> Optional.of(supportedTitle()),
        mock(DisplayNameResolver.class),
        new AssetUrlFactory(new AssetProperties("https://asset.test")),
        Clock.fixed(now, ZoneOffset.UTC),
        PROPERTIES);
  }

  private ScheduleRoomLinker linkerAt(Instant now) {
    return new ScheduleRoomLinker(repository, Clock.fixed(now, ZoneOffset.UTC), PROPERTIES);
  }

  private CreateScheduleSlotCommand createCommand(UUID member, Instant startsAt) {
    return new CreateScheduleSlotCommand(
        member, title, episode, episode, startsAt, UsageContext.NONE);
  }

  private static void assertThatRejected(ThrowingCallable call, ScheduleErrorCode expected) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            ScheduleException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
  }

  /** 이 DB의 트랜잭션 하나 — 서비스·잇기 빈을 손으로 만들어 프록시가 없으므로 호출자 트랜잭션을 여기서 연다. */
  private TransactionTemplate transactions() {
    return new TransactionTemplate(new DataSourceTransactionManager(dataSource));
  }

  /** 출발선에서 함께 출발해 트랜잭션 하나로 돈다 — 편성표 예외는 결과로 돌려준다. */
  private CompletableFuture<Object> inTransaction(CyclicBarrier start, Supplier<Object> work) {
    return CompletableFuture.supplyAsync(
        () -> {
          try {
            start.await(5, TimeUnit.SECONDS);
            return transactions().execute(status -> work.get());
          } catch (ScheduleException e) {
            return e;
          } catch (Exception e) {
            throw new IllegalStateException(e);
          }
        },
        executor);
  }

  /**
   * 앞 일을 트랜잭션 안에서 끝내고 커밋하지 않은 채 두고, 뒤 일을 다른 트랜잭션으로 시작한다. 뒤 일이 편성 행 잠금에서 기다리는 것을 확인한 뒤 앞을 커밋한다.
   *
   * @return 뒤 일의 결과 — 편성표 예외면 그 예외
   */
  private Object raceHoldingFirst(Supplier<Object> first, Supplier<Object> second)
      throws Exception {
    CountDownLatch firstDone = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    CompletableFuture<Object> holder =
        CompletableFuture.supplyAsync(
            () ->
                transactions()
                    .execute(
                        status -> {
                          Object result = first.get();
                          firstDone.countDown();
                          try {
                            release.await(10, TimeUnit.SECONDS);
                          } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                          }
                          return result;
                        }),
            executor);
    assertThat(firstDone.await(10, TimeUnit.SECONDS)).as("앞 일이 잠금을 잡았다").isTrue();

    CompletableFuture<Object> waiter =
        CompletableFuture.supplyAsync(
            () -> {
              try {
                return transactions().execute(status -> second.get());
              } catch (ScheduleException e) {
                return e;
              }
            },
            executor);
    awaitLockWaiter();
    assertThat(waiter).as("앞 트랜잭션이 열려 있는 동안 뒤 일은 끝나지 않는다").isNotDone();

    release.countDown();
    holder.get(10, TimeUnit.SECONDS);
    return waiter.get(10, TimeUnit.SECONDS);
  }

  private UUID roomOf(UUID slotId) {
    return JdbcClient.create(dataSource)
        .sql("SELECT room_uid FROM schedule_slot WHERE id = ?")
        .param(slotId)
        .query(UUID.class)
        .optional()
        .orElse(null);
  }

  private boolean cancelled(UUID slotId) {
    return JdbcClient.create(dataSource)
        .sql("SELECT cancelled_at IS NOT NULL FROM schedule_slot WHERE id = ?")
        .param(slotId)
        .query(Boolean.class)
        .single();
  }

  /** 1화짜리 작품 — 50분이라 30분 차이로 시작하는 두 편성이 겹친다. */
  private SupportedTitle supportedTitle() {
    return new SupportedTitle(
        title,
        null,
        new AnimeTitle("동시", null),
        null,
        null,
        List.of(
            new Season(
                1,
                List.of(
                    new Episode(
                        episode,
                        null,
                        1,
                        "81000001",
                        "https://www.netflix.com/watch/81000001",
                        "OK",
                        RUNTIME_SEC * 2)))));
  }

  /**
   * 앞 행을 커밋하지 않은 트랜잭션으로 넣어 두고, 뒤 행을 저장소로 넣는다. 뒤 요청이 제약에서 기다리는 것을 확인한 뒤 앞을 커밋한다.
   *
   * @return 뒤 요청의 결과
   */
  private SlotInsertOutcome raceAgainstOpenInsert(ScheduleSlotRow first, ScheduleSlotRow second)
      throws Exception {
    try (Connection winner = dataSource.getConnection()) {
      winner.setAutoCommit(false);
      insertRaw(winner, first);

      CompletableFuture<SlotInsertOutcome> loser =
          CompletableFuture.supplyAsync(() -> repository.insert(second, NOW), executor);
      awaitLockWaiter();
      assertThat(loser).as("앞 트랜잭션이 열려 있는 동안 뒤 요청은 끝나지 않는다").isNotDone();

      winner.commit();
      return loser.get(10, TimeUnit.SECONDS);
    }
  }

  private void insertRaw(Connection connection, ScheduleSlotRow row) throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement(
            """
            INSERT INTO schedule_slot (id, week_start, starts_at, ends_at, cowatch_title_id,
                                       start_cowatch_episode_id, end_cowatch_episode_id,
                                       scheduled_by, room_uid, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, NULL, now(), now())
            """)) {
      statement.setObject(1, row.id());
      statement.setObject(2, utc(row.weekStart()));
      statement.setObject(3, utc(row.startsAt()));
      statement.setObject(4, utc(row.endsAt()));
      statement.setLong(5, row.cowatchTitleId());
      statement.setLong(6, row.startCowatchEpisodeId());
      statement.setLong(7, row.endCowatchEpisodeId());
      statement.setObject(8, row.scheduledBy());
      statement.executeUpdate();
    }
  }

  /** 이 DB에서 잠금을 기다리는 연결이 생길 때까지 — 10초가 지나면 실패한다. */
  private void awaitLockWaiter() throws InterruptedException {
    JdbcClient monitor = JdbcClient.create(dataSource);
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (System.nanoTime() < deadline) {
      long waiting =
          monitor
              .sql(
                  """
                  SELECT count(*) FROM pg_stat_activity
                   WHERE datname = current_database() AND wait_event_type = 'Lock'
                  """)
              .query(Long.class)
              .single();
      if (waiting > 0) {
        return;
      }
      Thread.sleep(10);
    }
    fail("뒤 요청이 잠금 대기에 들지 않았다");
  }

  private long count() {
    return JdbcClient.create(dataSource)
        .sql("SELECT count(*) FROM schedule_slot")
        .query(Long.class)
        .single();
  }

  private static OffsetDateTime utc(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }
}
