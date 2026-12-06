package com.yris.cowatch.schedule.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.testsupport.PostgresDataJpaTest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 편성표 저장소의 SQL — 이번 주 고르기(매주 초기화·이어지는 편성), 이어진 방 상태, 한도·겹침 확인, TMDB 분, 방 잇기, 취소와 취소된 행 빼기.
 *
 * <p>공유 컨테이너의 {@code yris_cowatch}에서 테스트 트랜잭션 안에 돌고 롤백된다. 제약 위반이 트랜잭션을 중단시키는 넣기 결과는 자동 커밋 DB를 쓰는
 * {@code ScheduleSlotConcurrencyTest}가 본다.
 */
@PostgresDataJpaTest
class ScheduleSlotRepositoryTest {

  /** 새 주 월 00:05 KST — 이번 주는 11-02(월) 00:00 KST부터. */
  private static final Instant NOW = kst("2026-11-02T00:05:00");

  private static final Instant LAST_WEEK = Instant.parse("2026-10-25T15:00:00Z");
  private static final Instant THIS_WEEK = Instant.parse("2026-11-01T15:00:00Z");
  private static final Instant NEXT_WEEK = Instant.parse("2026-11-08T15:00:00Z");

  private static final UUID MEMBER = UUID.fromString("00000000-0000-7000-8000-000000000001");

  @Autowired private DataSource dataSource;

  private JdbcClient jdbc;
  private ScheduleSlotRepository repository;
  private long title;
  private long episode;

  @BeforeEach
  void setUp() {
    jdbc = JdbcClient.create(dataSource);
    repository = new ScheduleSlotRepository(jdbc);
    jdbc.sql("DELETE FROM schedule_slot").update();
    title =
        jdbc.sql("INSERT INTO cowatch_title (tmdb_id) VALUES (-380002) RETURNING id")
            .query(Long.class)
            .single();
    episode = episode(1, 24);
  }

  private static Instant kst(String localDateTime) {
    return OffsetDateTime.parse(localDateTime + "+09:00").toInstant();
  }

  private long episode(int number, Integer tmdbMinutes) {
    return jdbc.sql(
            """
            INSERT INTO cowatch_episode (cowatch_title_id, season_number, episode_number,
                                         cumulative_number, tmdb_season_number,
                                         tmdb_episode_number, auto_season_number,
                                         auto_episode_number, tmdb_runtime_min)
            VALUES (:title, 1, :number, :number, 1, :number, 1, :number, :minutes) RETURNING id
            """)
        .param("title", title)
        .param("number", number)
        .param("minutes", tmdbMinutes)
        .query(Long.class)
        .single();
  }

  /** 운영 편성 한 행을 넣는다. */
  private ScheduleSlotRow slot(Instant startsAt, long runtimeSec, UUID scheduledBy, UUID roomUid) {
    Instant weekStart =
        startsAt.isBefore(THIS_WEEK)
            ? LAST_WEEK
            : startsAt.isBefore(NEXT_WEEK) ? THIS_WEEK : NEXT_WEEK;
    ScheduleSlotRow row =
        new ScheduleSlotRow(
            UUID.randomUUID(),
            weekStart,
            startsAt,
            startsAt.plusSeconds(runtimeSec),
            title,
            episode,
            episode,
            scheduledBy,
            roomUid,
            null);
    assertThat(repository.insert(row, NOW)).isEqualTo(SlotInsertOutcome.INSERTED);
    return row;
  }

  private UUID room(String status) {
    return room(status, status.equals("ENDED") ? "EMPTY_TIMEOUT" : null);
  }

  private UUID room(String status, String endReason) {
    UUID roomUid = UUID.randomUUID();
    UUID host = UUID.randomUUID();
    boolean ended = status.equals("ENDED");
    jdbc.sql(
            """
            INSERT INTO room (room_uid, title, visibility, cowatch_title_id, start_cowatch_episode_id,
                              end_cowatch_episode_id, created_by, host_uid, host_version, status,
                              end_reason, created_at, ended_at, updated_at)
            VALUES (?, '편성 방', 'PUBLIC', ?, ?, ?, ?, ?, 0, ?, ?, now(), ?, now())
            """)
        .params(
            roomUid,
            title,
            episode,
            episode,
            host,
            host,
            status,
            endReason,
            ended ? OffsetDateTime.now(ZoneOffset.UTC) : null)
        .update();
    return roomUid;
  }

  @Test
  @DisplayName(
      "이번 주 — 이번 주에 시작한 편성과 지난 주에 시작해 아직 안 끝난 편성(일 23:30 → 월 00:20)을 시작 순으로, 끝난 지난 주·다음 주 편성은 뺀다")
  void selectsThisWeek() {
    ScheduleSlotRow finishedLastWeek = slot(kst("2026-11-01T22:00:00"), 3600, null, null);
    ScheduleSlotRow carriedOver = slot(kst("2026-11-01T23:30:00"), 3000, MEMBER, null);
    ScheduleSlotRow monday = slot(kst("2026-11-02T21:00:00"), 3000, MEMBER, null);
    ScheduleSlotRow sunday = slot(kst("2026-11-08T23:30:00"), 3600, null, null);
    ScheduleSlotRow nextWeek = slot(kst("2026-11-09T00:30:00"), 3000, null, null);

    List<WeekSlot> week = repository.findWeek(THIS_WEEK, NEXT_WEEK, NOW);

    assertThat(week)
        .extracting(w -> w.slot().id())
        .containsExactly(carriedOver.id(), monday.id(), sunday.id())
        .doesNotContain(finishedLastWeek.id(), nextWeek.id());
    assertThat(week.getFirst().slot()).isEqualTo(carriedOver);
  }

  @Test
  @DisplayName("이번 주 조회는 편성마다 디스코드 이벤트 ID를 싣는다 — 맞춰 두지 않은 편성은 null")
  void readsDiscordEventId() {
    ScheduleSlotRow withEvent = slot(kst("2026-11-02T21:00:00"), 1800, null, null);
    slot(kst("2026-11-02T22:00:00"), 1800, null, null);
    repository.recordDiscordEvent(withEvent.id(), "1300000000000000001");

    assertThat(repository.findWeek(THIS_WEEK, NEXT_WEEK, NOW))
        .extracting(w -> w.slot().discordEventId())
        .containsExactly("1300000000000000001", null);
  }

  @Test
  @DisplayName("끝 시각이 지금과 같은 지난 주 편성은 끝난 것으로 보고 뺀다")
  void dropsLastWeekSlotEndingNow() {
    slot(kst("2026-11-01T23:30:00"), 2100, null, null);

    assertThat(repository.findWeek(THIS_WEEK, NEXT_WEEK, NOW)).isEmpty();
  }

  @Test
  @DisplayName("이어진 방의 상태·종료 사유를 방 표에서 붙인다 — 방이 없거나 방 행이 없으면 null")
  void joinsRoomStatus() {
    UUID live = room("LIVE");
    UUID ended = room("ENDED");
    UUID completed = room("ENDED", "EPISODE_COMPLETED");
    slot(kst("2026-11-02T20:00:00"), 1800, null, null);
    slot(kst("2026-11-02T21:00:00"), 1800, null, live);
    slot(kst("2026-11-02T22:00:00"), 1800, null, ended);
    slot(kst("2026-11-02T23:00:00"), 1800, null, UUID.randomUUID());
    slot(kst("2026-11-03T00:00:00"), 1800, null, completed);

    List<WeekSlot> week = repository.findWeek(THIS_WEEK, NEXT_WEEK, NOW);

    assertThat(week)
        .extracting(WeekSlot::roomStatus)
        .containsExactly(null, RoomStatus.LIVE, RoomStatus.ENDED, null, RoomStatus.ENDED);
    assertThat(week)
        .extracting(WeekSlot::roomEndReason)
        .containsExactly(null, null, "EMPTY_TIMEOUT", null, "EPISODE_COMPLETED");
    assertThat(week)
        .extracting(WeekSlot::roomCompleted)
        .containsExactly(false, false, false, false, true);
  }

  @Test
  @DisplayName("방 잇기 잠금 조회도 이어진 방의 상태·종료 사유를 붙인다 — 잠금은 편성 행만(왼쪽 조인의 방 쪽은 잠글 수 없다)")
  void locksSlotWithRoomEndReason() {
    UUID completed = room("ENDED", "EPISODE_COMPLETED");
    ScheduleSlotRow linked = slot(kst("2026-11-02T21:00:00"), 1800, null, completed);
    ScheduleSlotRow unlinked = slot(kst("2026-11-02T22:00:00"), 1800, null, null);

    assertThat(repository.findForUpdate(linked.id()))
        .hasValueSatisfying(
            w -> {
              assertThat(w.slot()).isEqualTo(linked);
              assertThat(w.roomStatus()).isEqualTo(RoomStatus.ENDED);
              assertThat(w.roomEndReason()).isEqualTo("EPISODE_COMPLETED");
              assertThat(w.roomCompleted()).isTrue();
            });
    assertThat(repository.findForUpdate(unlinked.id()))
        .hasValueSatisfying(
            w -> {
              assertThat(w.roomStatus()).isNull();
              assertThat(w.roomEndReason()).isNull();
              assertThat(w.roomCompleted()).isFalse();
            });
  }

  @Test
  @DisplayName("회원 주 한도 확인은 그 회원·그 주만 본다")
  void checksMemberWeek() {
    slot(kst("2026-11-02T21:00:00"), 1800, MEMBER, null);

    assertThat(repository.existsForMember(MEMBER, THIS_WEEK)).isTrue();
    assertThat(repository.existsForMember(MEMBER, NEXT_WEEK)).isFalse();
    assertThat(repository.existsForMember(UUID.randomUUID(), THIS_WEEK)).isFalse();
  }

  @Test
  @DisplayName("겹침 확인 — 1초라도 겹치면 참, 끝과 시작이 맞닿기만 하면 거짓")
  void checksOverlap() {
    Instant start = kst("2026-11-02T21:00:00");
    slot(start, 3600, null, null);

    assertThat(repository.overlaps(start.plusSeconds(3599), start.plusSeconds(7200))).isTrue();
    assertThat(repository.overlaps(start.minusSeconds(60), start.plusSeconds(1))).isTrue();
    assertThat(repository.overlaps(start.plusSeconds(3600), start.plusSeconds(7200))).isFalse();
    assertThat(repository.overlaps(start.minusSeconds(1800), start)).isFalse();
  }

  @Test
  @DisplayName("TMDB 분은 물은 회차 중 값이 있고 지우지 않은 회차만 돌려준다")
  void readsTmdbMinutes() {
    long noMinutes = episode(2, null);
    long deleted = episode(3, 23);
    jdbc.sql("UPDATE cowatch_episode SET deleted_at = now() WHERE id = ?").param(deleted).update();

    assertThat(repository.tmdbRuntimeMinutes(List.of(episode, noMinutes, deleted, -1L)))
        .isEqualTo(Map.of(episode, 24));
    assertThat(repository.tmdbRuntimeMinutes(List.of())).isEmpty();
  }

  @Test
  @DisplayName("방 잇기 — 잠그고 읽은 편성에 방을 적고, 다른 방으로 다시 이으면 옛 방은 편성 시작 시각이 없다")
  void linksAndRelinksRoom() {
    ScheduleSlotRow row = slot(kst("2026-11-02T21:00:00"), 1800, MEMBER, null);
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();

    assertThat(repository.findForUpdate(row.id()).map(WeekSlot::slot)).contains(row);
    assertThat(repository.linkRoom(row.id(), first, NOW)).isEqualTo(1);
    assertThat(repository.startsAtOfRoom(first)).contains(row.startsAt());
    assertThat(repository.findForUpdate(row.id()))
        .hasValueSatisfying(r -> assertThat(r.slot().roomUid()).isEqualTo(first));

    assertThat(repository.linkRoom(row.id(), second, NOW.plusSeconds(60))).isEqualTo(1);
    assertThat(repository.startsAtOfRoom(second)).contains(row.startsAt());
    assertThat(repository.startsAtOfRoom(first)).isEmpty();
    assertThat(
            jdbc.sql("SELECT updated_at FROM schedule_slot WHERE id = ?")
                .param(row.id())
                .query(OffsetDateTime.class)
                .single()
                .toInstant())
        .isEqualTo(NOW.plusSeconds(60));
  }

  @Test
  @DisplayName("취소하면 취소·고친 시각을 채우고, 이미 취소된 편성·없는 편성은 0행이다")
  void cancelsSlot() {
    ScheduleSlotRow row = slot(kst("2026-11-02T21:00:00"), 1800, MEMBER, null);
    Instant at = NOW.plusSeconds(60);

    assertThat(repository.cancel(row.id(), at)).isEqualTo(1);
    assertThat(repository.cancel(row.id(), at.plusSeconds(60))).as("이미 취소됨").isZero();
    assertThat(repository.cancel(UUID.randomUUID(), at)).as("없는 편성").isZero();
    assertThat(
            jdbc.sql("SELECT cancelled_at, updated_at FROM schedule_slot WHERE id = ?")
                .param(row.id())
                .query(
                    (rs, n) ->
                        List.of(
                            rs.getObject("cancelled_at", OffsetDateTime.class).toInstant(),
                            rs.getObject("updated_at", OffsetDateTime.class).toInstant()))
                .single())
        .containsExactly(at, at);
  }

  @Test
  @DisplayName("취소된 편성은 어디에도 없다 — 이번 주 조회·회원 주 확인·겹침 확인·잠금 조회·방 잇기·방 요약 복구 모두에서 빠진다")
  void hidesCancelledSlot() {
    UUID live = room("LIVE");
    ScheduleSlotRow kept = slot(kst("2026-11-02T20:00:00"), 1800, null, null);
    ScheduleSlotRow cancelled = slot(kst("2026-11-02T21:00:00"), 1800, MEMBER, live);
    assertThat(repository.cancel(cancelled.id(), NOW)).isEqualTo(1);

    assertThat(repository.findWeek(THIS_WEEK, NEXT_WEEK, NOW))
        .extracting(w -> w.slot().id())
        .containsExactly(kept.id());
    assertThat(repository.existsForMember(MEMBER, THIS_WEEK)).isFalse();
    assertThat(repository.overlaps(cancelled.startsAt(), cancelled.endsAt())).isFalse();
    assertThat(repository.findForUpdate(cancelled.id())).isEmpty();
    assertThat(repository.linkRoom(cancelled.id(), UUID.randomUUID(), NOW)).isZero();
    assertThat(repository.startsAtOfRoom(live)).isEmpty();
  }

  @Test
  @DisplayName("없는 편성은 잠가 읽어도 빈 값이고 이어도 0행이다")
  void missingSlot() {
    UUID unknown = UUID.randomUUID();

    assertThat(repository.findForUpdate(unknown)).isEmpty();
    assertThat(repository.linkRoom(unknown, UUID.randomUUID(), NOW)).isZero();
  }
}
