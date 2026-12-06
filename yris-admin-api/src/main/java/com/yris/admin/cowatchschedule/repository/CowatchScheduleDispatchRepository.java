package com.yris.admin.cowatchschedule.repository;

import com.yris.admin.cowatchschedule.entity.CowatchScheduleDispatch;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_admin.cowatch_schedule_dispatch} 접근 — 편성 실행 차지의 조건부 INSERT 하나와 조건부 UPDATE 넷.
 *
 * <p>모두 영향 행 수로 판정한다: 1이면 이 태스크 몫, 0이면 다른 태스크가 먼저 바꿨다. UPDATE 는 전부 {@code attempt}와 {@code
 * finished_at IS NULL}을 조건으로 단다 — 읽은 뒤 다른 태스크가 다시 차지했거나 끝낸 행을 덮어쓰지 않는다({@code
 * NicknameAiReviewRepository#confirm} 선례).
 */
public interface CowatchScheduleDispatchRepository
    extends JpaRepository<CowatchScheduleDispatch, UUID> {

  /** 끝나지 않은 차지 전부 — 되살리기·정리 대상. 편성은 주에 수십 칸이라 페이지가 없다. */
  @Query("select d from CowatchScheduleDispatch d where d.finishedAt is null")
  List<CowatchScheduleDispatch> findUnfinished();

  /**
   * 처음 차지 — 행이 없을 때만 넣는다. 동시에 두 태스크가 넣으면 PK 가 하나만 받는다.
   *
   * @return 1 이면 이 태스크가 차지했다, 0 이면 이미 누가 차지했다
   */
  @Modifying
  @Query(
      value =
          """
          INSERT INTO cowatch_schedule_dispatch (slot_id, account_uid, attempt, created_at, updated_at)
          VALUES (:slotId, :accountUid, 1, :now, :now)
          ON CONFLICT (slot_id) DO NOTHING
          """,
      nativeQuery = true)
  int claim(
      @Param("slotId") UUID slotId,
      @Param("accountUid") UUID accountUid,
      @Param("now") Instant now);

  /**
   * 다시 차지 — 다시 시도·되살리기. 읽은 차지 횟수 그대로이고 마지막 차지가 {@code leaseBefore} 이전일 때만 횟수를 올리고 계정을 바꾼다.
   *
   * <p>시각 조건은 막 차지한 행(다른 태스크가 지금 봇을 만드는 중)을 「실패한 행」으로 오인해 가로채지 않게 한다.
   *
   * <p>봇 칸은 두고 {@code instance_id}만 비운다 — 옛 봇을 지우기 전에 실패해도 다음 실행이 그 봇을 다시 지울 수 있고, 지운 뒤 실패해도 「같은
   * 감독에서 사라짐(누가 지움)」으로 오인하지 않는다.
   *
   * @return 1 이면 이 태스크가 차지했다
   */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      """
      update CowatchScheduleDispatch d
         set d.attempt = d.attempt + 1, d.instanceId = null, d.accountUid = :accountUid,
             d.updatedAt = :now
       where d.slotId = :slotId and d.attempt = :attempt and d.finishedAt is null
         and d.updatedAt <= :leaseBefore
      """)
  int retake(
      @Param("slotId") UUID slotId,
      @Param("attempt") int attempt,
      @Param("accountUid") UUID accountUid,
      @Param("now") Instant now,
      @Param("leaseBefore") Instant leaseBefore);

  /**
   * 만든 봇(또는 되찾은 봇)을 적는다 — 그 차지 그대로일 때만. 되살리기의 옛 봇 번호를 덮는다.
   *
   * @return 1 이면 적었다
   */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      """
      update CowatchScheduleDispatch d
         set d.botId = :botId, d.instanceId = :instanceId, d.updatedAt = :now
       where d.slotId = :slotId and d.attempt = :attempt and d.finishedAt is null
      """)
  int recordBot(
      @Param("slotId") UUID slotId,
      @Param("attempt") int attempt,
      @Param("botId") UUID botId,
      @Param("instanceId") String instanceId,
      @Param("now") Instant now);

  /**
   * 고른 계정을 놓는다 — 감독이 「그 계정 봇이 이미 있음」으로 거절했을 때. 남의 봇을 이 편성 봇으로 되찾지 않게 한다.
   *
   * @return 1 이면 놓았다
   */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      """
      update CowatchScheduleDispatch d
         set d.accountUid = null
       where d.slotId = :slotId and d.attempt = :attempt and d.finishedAt is null
      """)
  int releaseAccount(@Param("slotId") UUID slotId, @Param("attempt") int attempt);

  /**
   * 끝 — 봇을 지워 계정을 돌려줬거나 지울 봇이 없다. 같은 끝을 두 번 실행해도 두 번째는 0행이다.
   *
   * @return 1 이면 끝냈다
   */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      """
      update CowatchScheduleDispatch d
         set d.finishedAt = :now, d.updatedAt = :now
       where d.slotId = :slotId and d.attempt = :attempt and d.finishedAt is null
      """)
  int finish(
      @Param("slotId") UUID slotId, @Param("attempt") int attempt, @Param("now") Instant now);
}
