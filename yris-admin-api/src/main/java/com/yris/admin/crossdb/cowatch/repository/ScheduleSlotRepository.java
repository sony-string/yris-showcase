package com.yris.admin.crossdb.cowatch.repository;

import com.yris.admin.crossdb.cowatch.entity.ScheduleSlot;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_cowatch.schedule_slot} 접근 — 편성 실행 예약 작업·편성표 조회의 재료와 운영 편성 넣기·취소(편성표 계약 v2 「admin-api가
 * 따를 것」). 배선은 {@code CowatchJpaConfig}가 준다.
 *
 * <p>읽기는 모두 {@code cancelled_at IS NULL}을 건다 — 취소된 편성은 어디에도 없는 것으로 본다. 시각 인자는 앱 시계다(DB {@code
 * now()}를 쓰지 않는다).
 */
public interface ScheduleSlotRepository extends JpaRepository<ScheduleSlot, UUID> {

  /**
   * 봇을 띄울 편성 — 취소되지 않았고, 문을 여는 시각({@code starts_at − 앞당김})이 지났고 아직 끝나지 않은 칸. 시작 시각 순.
   *
   * <p>편성끼리 겹치지 않으므로 많아야 둘(앞 편성이 아직 도는 중에 다음 편성 문이 열린 때)이다.
   *
   * <p>5초마다 부른다. 행은 지우지 않아 쌓이므로 시작 시각 아래 끝({@code startedAfter})도 걸어 시작 시각 색인이 좁은 구간만 읽게 한다 — 길이가
   * 3시간 이하(DB 제약)라 아직 안 끝난 칸은 모두 지금 − 3시간 뒤에 시작했다.
   *
   * @param startedAfter 지금 − 편성 길이 상한 — 시작 시각이 이보다 뒤인 칸
   * @param openBefore 지금 + 앞당김 — 시작 시각이 이 이하인 칸
   * @param now 지금 — 끝 시각이 이보다 뒤인 칸
   */
  @Query(
      "select s from ScheduleSlot s"
          + " where s.cancelledAt is null and s.startsAt > :startedAfter"
          + " and s.startsAt <= :openBefore and s.endsAt > :now"
          + " order by s.startsAt")
  List<ScheduleSlot> findDue(
      @Param("startedAfter") Instant startedAfter,
      @Param("openBefore") Instant openBefore,
      @Param("now") Instant now);

  /** 그 편성들 중 취소되지 않은 것 — 없는(지운)·취소된 편성은 빠진다. */
  @Query("select s from ScheduleSlot s where s.id in :ids and s.cancelledAt is null")
  List<ScheduleSlot> findActiveByIds(@Param("ids") Collection<UUID> ids);

  /**
   * 이번 주 편성표 — 취소되지 않았고, 시작이 다음 주 월 00:00 KST 전이며, 이번 주에 시작했거나 아직 끝나지 않은 칸. 시작 시각 순.
   *
   * <p>지난 주에 시작해 아직 안 끝난 편성(일 23:30 → 월 00:20)도 나온다.
   */
  @Query(
      "select s from ScheduleSlot s"
          + " where s.cancelledAt is null and s.startsAt < :weekEnd"
          + " and (s.startsAt >= :weekStart or s.endsAt > :now)"
          + " order by s.startsAt")
  List<ScheduleSlot> findWeek(
      @Param("weekStart") Instant weekStart,
      @Param("weekEnd") Instant weekEnd,
      @Param("now") Instant now);

  /**
   * 운영 편성 한 줄 넣기 — {@code scheduled_by}·{@code room_uid}·{@code cancelled_at}은 NULL 이다. 시간
   * 겹침(23P01)·30분 단위·길이·주 시작 값(23514)·없는 작품·회차(23503)는 표가 막아 예외로 돌아온다.
   *
   * <p>{@code @Immutable} 매핑이라 영속화 대신 네이티브 문장 하나다.
   *
   * @return 넣은 행 수(1)
   */
  @Modifying
  @Query(
      value =
          """
          INSERT INTO schedule_slot (id, week_start, starts_at, ends_at, cowatch_title_id,
                                     start_cowatch_episode_id, end_cowatch_episode_id,
                                     scheduled_by, room_uid, cancelled_at, created_at, updated_at,
                                     provider)
          VALUES (:id, :weekStart, :startsAt, :endsAt, :titleId, :startEpisodeId, :endEpisodeId,
                  NULL, NULL, NULL, :now, :now, :provider)
          """,
      nativeQuery = true)
  int insertOperatorSlot(
      @Param("id") UUID id,
      @Param("weekStart") Instant weekStart,
      @Param("startsAt") Instant startsAt,
      @Param("endsAt") Instant endsAt,
      @Param("titleId") long cowatchTitleId,
      @Param("startEpisodeId") long startCowatchEpisodeId,
      @Param("endEpisodeId") long endCowatchEpisodeId,
      @Param("provider") String provider,
      @Param("now") Instant now);

  /**
   * 운영 편성 취소 — 계약의 조건부 UPDATE 그대로. 운영 편성이고 취소되지 않았고 이어진 방이 없고 취소 마감 전일 때만 {@code
   * cancelled_at}·{@code updated_at}을 채운다(GRANT 도 그 두 칸뿐이다).
   *
   * @param closesAfter 지금 + 취소 마감(1시간) — 시작 시각이 이보다 뒤여야 한다
   * @return 바뀐 행 수 — 0 이면 없음·회원 편성·이미 취소·방 열림·마감 지남
   */
  @Modifying(clearAutomatically = true)
  @Query(
      value =
          """
          UPDATE schedule_slot
             SET cancelled_at = :now, updated_at = :now
           WHERE id = :id
             AND scheduled_by IS NULL
             AND cancelled_at IS NULL
             AND room_uid IS NULL
             AND starts_at > :closesAfter
          """,
      nativeQuery = true)
  int cancelOperatorSlot(
      @Param("id") UUID id, @Param("now") Instant now, @Param("closesAfter") Instant closesAfter);
}
