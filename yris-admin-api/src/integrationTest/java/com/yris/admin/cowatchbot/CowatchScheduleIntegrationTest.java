package com.yris.admin.cowatchbot;

import com.yris.admin.testsupport.MutableClock;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;

/**
 * 편성표 API IT 의 바탕 — 시계 봇 IT 와 같은 컨텍스트(시계 고정 {@code 2026-10-21T08:00Z} = 수 17:00 KST, 작품 T·F·H, 회원
 * 픽스처)를 쓰려고 이 패키지에 둔다. 편성 표는 형제 cowatch-api 마이그레이션(V21 {@code schedule_slot}, 계약 v2)으로 선다.
 *
 * <p>이번 주는 10-19(월) 00:00 ~ 10-26(월) 00:00 KST(= {@code 2026-10-18T15:00Z} ~ {@code
 * 2026-10-25T15:00Z}). 작품 T 에 포스터 키 {@code covers/titan.jpg}를 둔다(에셋 base {@code https://cdn.test}).
 */
abstract class CowatchScheduleIntegrationTest extends CowatchBotIntegrationTest {

  static final ZoneId KST = ZoneId.of("Asia/Seoul");
  static final Instant WEEK_START = Instant.parse("2026-10-18T15:00:00Z");
  static final Instant WEEK_END = Instant.parse("2026-10-25T15:00:00Z");
  static final String COVER_URL = "https://cdn.test/covers/titan.jpg";

  /** T S1E1~S1E2 의 러닝타임 합 — 1,560초 × 2 = 52분. */
  static final Duration TWO_EPISODES = Duration.ofMinutes(52);

  @BeforeEach
  void coverForTitan() {
    cowatchDb
        .sql("UPDATE cowatch_title SET cover_asset_key = 'covers/titan.jpg' WHERE id = 3")
        .update();
  }

  MutableClock testClock() {
    return (MutableClock) clock;
  }

  /** 시작 시각의 KST 주 월 00:00 — 표 CHECK({@code ck_schedule_slot_week_start})가 요구하는 값. */
  static Instant weekStartOf(Instant startsAt) {
    return startsAt
        .atZone(KST)
        .toLocalDate()
        .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        .atStartOfDay(KST)
        .toInstant();
  }

  /** 편성 한 칸을 SQL 로 바로 넣는다(회원 편성·방 이음·취소 흉내 포함). 시작은 30분 단위여야 한다. */
  void insertSlot(
      UUID id,
      Instant startsAt,
      Instant endsAt,
      long titleId,
      long startEpisode,
      long endEpisode,
      UUID scheduledBy,
      UUID roomUid,
      Instant cancelledAt) {
    cowatchDb
        .sql(
            """
            INSERT INTO schedule_slot (id, week_start, starts_at, ends_at, cowatch_title_id,
                                       start_cowatch_episode_id, end_cowatch_episode_id,
                                       scheduled_by, room_uid, cancelled_at, created_at, updated_at)
            VALUES (:id, :week, :starts, :ends, :title, :start, :end, :by, :room, :cancelled,
                    :at, :at)
            """)
        .param("id", id)
        .param("week", Timestamp.from(weekStartOf(startsAt)))
        .param("starts", Timestamp.from(startsAt))
        .param("ends", Timestamp.from(endsAt))
        .param("title", titleId)
        .param("start", startEpisode)
        .param("end", endEpisode)
        .param("by", scheduledBy)
        .param("room", roomUid)
        .param("cancelled", cancelledAt == null ? null : Timestamp.from(cancelledAt))
        .param("at", Timestamp.from(NOW.minus(Duration.ofDays(1))))
        .update();
  }

  /** T S1E1~S1E2(52분) 운영 편성. */
  void insertOperatorSlot(UUID id, Instant startsAt) {
    insertSlot(id, startsAt, startsAt.plus(TWO_EPISODES), T, T_S1E1, T_S1E1 + 1, null, null, null);
  }

  /** 편성 행 하나 — 시각 칸은 {@link Instant}로 돌려준다. */
  Map<String, Object> slotRow(UUID id) {
    Map<String, Object> row =
        new LinkedHashMap<>(
            cowatchDb
                .sql("SELECT * FROM schedule_slot WHERE id = :id")
                .param("id", id)
                .query()
                .singleRow());
    row.replaceAll(
        (key, value) -> value instanceof Timestamp timestamp ? timestamp.toInstant() : value);
    return row;
  }

  List<UUID> slotIds() {
    return cowatchDb
        .sql("SELECT id FROM schedule_slot ORDER BY starts_at")
        .query(UUID.class)
        .list();
  }

  long slotCount() {
    return cowatchDb.sql("SELECT count(*) FROM schedule_slot").query(Long.class).single();
  }

  /** 운영 편성 넣기 본문 — T 의 회차 범위와 시작 시각 원문. */
  static String slotBody(long titleId, long start, long end, String startsAt) {
    return """
        {"cowatchTitleId":%d,"episodeRange":{"startCowatchEpisodeId":%d,"endCowatchEpisodeId":%d},
         "startsAt":"%s"}
        """
        .formatted(titleId, start, end, startsAt);
  }
}
