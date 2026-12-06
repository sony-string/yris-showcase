package com.yris.core.animelike.repository;

import com.yris.core.animelike.entity.AnimeLike;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 좋아요 저장소.
 *
 * <p>넣기가 네이티브인 이유는 가이드 요청 저장소와 같다 — {@code ON CONFLICT}로 같은 버튼을 두 번 누른 경합을 DB에 흡수시킨다. 인덱스가 부분 인덱스라
 * 충돌 대상에 같은 {@code WHERE} 조건을 붙인다.
 */
public interface AnimeLikeRepository extends Repository<AnimeLike, Long> {

  @Modifying
  @Query(
      value =
          """
          INSERT INTO anime_like (anime_id, user_id)
          VALUES (:animeId, :userId)
          ON CONFLICT (anime_id, user_id) WHERE user_id IS NOT NULL DO NOTHING
          """,
      nativeQuery = true)
  void insertForMember(@Param("animeId") long animeId, @Param("userId") long userId);

  @Modifying
  @Query(
      value =
          """
          INSERT INTO anime_like (anime_id, visitor_id)
          VALUES (:animeId, :visitorId)
          ON CONFLICT (anime_id, visitor_id) WHERE visitor_id IS NOT NULL DO NOTHING
          """,
      nativeQuery = true)
  void insertForVisitor(@Param("animeId") long animeId, @Param("visitorId") UUID visitorId);

  @Modifying
  @Query("delete from AnimeLike l where l.animeId = :animeId and l.userId = :userId")
  void deleteForMember(@Param("animeId") long animeId, @Param("userId") long userId);

  @Modifying
  @Query("delete from AnimeLike l where l.animeId = :animeId and l.visitorId = :visitorId")
  void deleteForVisitor(@Param("animeId") long animeId, @Param("visitorId") UUID visitorId);

  boolean existsByAnimeIdAndUserId(long animeId, long userId);

  boolean existsByAnimeIdAndVisitorId(long animeId, UUID visitorId);

  /** 그날의 작품별 좋아요 수를 남긴다 — 이미 그날 줄이 있으면 그 작품은 건너뛴다(하루 한 벌). */
  @Modifying
  @Query(
      value =
          """
          INSERT INTO anime_like_daily_snapshot (snapshot_date, anime_id, like_count)
          SELECT :date, anime_id, count(*) FROM anime_like GROUP BY anime_id
          ON CONFLICT DO NOTHING
          """,
      nativeQuery = true)
  void insertDailySnapshot(@Param("date") LocalDate date);

  /**
   * @return 지운 줄 수
   */
  @Modifying
  @Query(
      value = "DELETE FROM anime_like_daily_snapshot WHERE snapshot_date < :threshold",
      nativeQuery = true)
  int deleteDailySnapshotsBefore(@Param("threshold") LocalDate threshold);
}
