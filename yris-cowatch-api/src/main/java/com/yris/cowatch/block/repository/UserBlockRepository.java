package com.yris.cowatch.block.repository;

import com.yris.cowatch.block.entity.UserBlock;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** 차단 행 — 쿼리 모두 UNIQUE 인덱스의 앞 컬럼({@code blocker_user_id})으로 그 사용자 행만 읽는다. */
public interface UserBlockRepository extends JpaRepository<UserBlock, Long> {

  /**
   * 차단한 사람의 전체 차단 수와 그중 대상의 수(0 또는 1)를 한 번에 센다.
   *
   * @param blocker 차단한 사람
   * @param target 차단할 대상
   */
  @Query(
      value =
          """
          SELECT count(*) AS total,
                 count(*) FILTER (WHERE blocked_user_id = :target) AS existing
            FROM user_block
           WHERE blocker_user_id = :blocker
          """,
      nativeQuery = true)
  BlockCounts countBlocks(UUID blocker, UUID target);

  /**
   * 차단 행을 넣는다. 같은 쌍이 이미 있으면 아무것도 하지 않는다 — 동시에 온 같은 차단을 UNIQUE 제약이 한 건으로 만든다.
   *
   * @param roomId 비회원을 차단한 방 — 회원 차단이거나 방을 모르면 null
   * @return 넣은 행 수(0 또는 1)
   */
  @Modifying
  @Query(
      value =
          """
          INSERT INTO user_block (blocker_user_id, blocked_user_id, room_id)
          VALUES (:blocker, :target, :roomId)
          ON CONFLICT (blocker_user_id, blocked_user_id) DO NOTHING
          """,
      nativeQuery = true)
  int insertIfAbsent(UUID blocker, UUID target, String roomId);

  /**
   * 차단한 사람이 차단한 UID 전부. 순서는 보장하지 않는다.
   *
   * @param blocker 차단한 사람
   */
  @Query(
      value = "SELECT blocked_user_id FROM user_block WHERE blocker_user_id = :blocker",
      nativeQuery = true)
  List<UUID> findBlockedUserIds(UUID blocker);

  /**
   * 차단한 사람이 차단한 UID와 비회원을 차단한 방, 나중에 차단한 사람이 앞이다. 차단 시각이 같으면 나중에 넣은 행이 앞이다.
   *
   * @param blocker 차단한 사람
   */
  @Query(
      value =
          """
          SELECT blocked_user_id AS blockedUserId, room_id AS roomId
            FROM user_block
           WHERE blocker_user_id = :blocker
           ORDER BY created_at DESC, id DESC
          """,
      nativeQuery = true)
  List<BlockedRow> findBlockedLatestFirst(UUID blocker);

  /**
   * 차단 행을 지운다. 지울 행이 없으면 아무것도 하지 않는다.
   *
   * @param blocker 차단한 사람
   * @param target 해제할 대상
   */
  @Modifying
  @Query(
      value =
          "DELETE FROM user_block WHERE blocker_user_id = :blocker AND blocked_user_id = :target",
      nativeQuery = true)
  void deleteBlock(UUID blocker, UUID target);

  /**
   * 그 사용자들이 차단했거나 차단당한 행을 지운다.
   *
   * @return 지운 행 수
   */
  @Modifying
  @Query(
      value =
          "DELETE FROM user_block WHERE blocked_user_id IN (:userIds) OR blocker_user_id IN (:userIds)",
      nativeQuery = true)
  int deleteInvolving(Collection<UUID> userIds);

  /** {@link #findBlockedLatestFirst}의 한 행. */
  interface BlockedRow {

    /** 차단당한 사람. */
    UUID getBlockedUserId();

    /** 비회원을 차단한 방. 없으면 null. */
    String getRoomId();
  }

  /** {@link #countBlocks}의 결과. */
  interface BlockCounts {

    /** 차단한 사람의 전체 차단 수. */
    long getTotal();

    /** 대상이 이미 차단돼 있으면 1, 아니면 0. */
    long getExisting();
  }
}
