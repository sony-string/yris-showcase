package com.yris.core.guiderequest.repository;

import com.yris.core.guiderequest.entity.GuideRequest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 가이드 요청 저장소.
 *
 * <p>넣기가 네이티브인 이유: {@code ON CONFLICT}는 JPQL에 없다. 「있는지 보고 없으면 넣기」로 바꾸면 확인과 삽입 사이가 원자적이지 않아 같은 버튼을 두
 * 번 누른 요청이 유일 인덱스 위반 500 으로 터진다 — 인덱스를 중재자로 쓰는 한 문장이 그 경합을 DB에 흡수시킨다. 인덱스가 부분 인덱스라 충돌 대상에 같은 {@code
 * WHERE} 조건을 붙여야 PostgreSQL 이 그 인덱스를 고른다.
 */
public interface GuideRequestRepository extends Repository<GuideRequest, Long> {

  @Modifying
  @Query(
      value =
          """
          INSERT INTO guide_request (anime_id, user_id)
          VALUES (:animeId, :userId)
          ON CONFLICT (anime_id, user_id) WHERE user_id IS NOT NULL DO NOTHING
          """,
      nativeQuery = true)
  void insertForMember(@Param("animeId") long animeId, @Param("userId") long userId);

  @Modifying
  @Query(
      value =
          """
          INSERT INTO guide_request (anime_id, visitor_id)
          VALUES (:animeId, :visitorId)
          ON CONFLICT (anime_id, visitor_id) WHERE visitor_id IS NOT NULL DO NOTHING
          """,
      nativeQuery = true)
  void insertForVisitor(@Param("animeId") long animeId, @Param("visitorId") UUID visitorId);

  @Modifying
  @Query("delete from GuideRequest g where g.animeId = :animeId and g.userId = :userId")
  void deleteForMember(@Param("animeId") long animeId, @Param("userId") long userId);

  @Modifying
  @Query("delete from GuideRequest g where g.animeId = :animeId and g.visitorId = :visitorId")
  void deleteForVisitor(@Param("animeId") long animeId, @Param("visitorId") UUID visitorId);

  @Query("select g.animeId from GuideRequest g where g.userId = :userId order by g.animeId")
  List<Long> findAnimeIdsByUserId(@Param("userId") long userId);

  @Query("select g.animeId from GuideRequest g where g.visitorId = :visitorId order by g.animeId")
  List<Long> findAnimeIdsByVisitorId(@Param("visitorId") UUID visitorId);

  /**
   * 옮기기 1단계 — 회원이 이미 요청한 작품의 방문자 행을 지운다.
   *
   * <p>이 단계가 먼저인 이유: 그대로 회원 행으로 바꾸면 같은 (작품, 계정) 이 둘이 되어 유일 인덱스에 걸린다. 남기는 쪽은 회원 행이다 — 요청 시각이 더 이른지
   * 따지지 않는 것은 어느 쪽을 남겨도 요청 수가 같기 때문이다.
   */
  @Modifying
  @Query(
      value =
          """
          DELETE FROM guide_request v
           WHERE v.visitor_id = :visitorId
             AND EXISTS (SELECT 1 FROM guide_request m
                          WHERE m.user_id = :userId AND m.anime_id = v.anime_id)
          """,
      nativeQuery = true)
  void deleteVisitorDuplicatesOfMember(
      @Param("visitorId") UUID visitorId, @Param("userId") long userId);

  /** 옮기기 2단계 — 남은 방문자 행을 회원 행으로 바꾼다. 요청 시각은 그대로 둔다. */
  @Modifying
  @Query(
      value =
          """
          UPDATE guide_request
             SET user_id = :userId, visitor_id = NULL
           WHERE visitor_id = :visitorId
          """,
      nativeQuery = true)
  void reassignVisitorToMember(@Param("visitorId") UUID visitorId, @Param("userId") long userId);

  /** 넘겨받기 1단계 — 받는 번호가 이미 요청한 작품의 주는 번호 행을 지운다. 회원 옮기기 1단계와 같은 이유다(유일 인덱스). */
  @Modifying
  @Query(
      value =
          """
          DELETE FROM guide_request v
           WHERE v.visitor_id = :fromVisitorId
             AND EXISTS (SELECT 1 FROM guide_request t
                          WHERE t.visitor_id = :toVisitorId AND t.anime_id = v.anime_id)
          """,
      nativeQuery = true)
  void deleteVisitorDuplicatesOfVisitor(
      @Param("fromVisitorId") UUID fromVisitorId, @Param("toVisitorId") UUID toVisitorId);

  /** 넘겨받기 2단계 — 남은 행의 방문자 번호를 바꾼다. 요청 시각은 그대로 둔다(보존 기간도 처음 요청부터 센다). */
  @Modifying
  @Query(
      value =
          """
          UPDATE guide_request
             SET visitor_id = :toVisitorId
           WHERE visitor_id = :fromVisitorId
          """,
      nativeQuery = true)
  void reassignVisitorToVisitor(
      @Param("fromVisitorId") UUID fromVisitorId, @Param("toVisitorId") UUID toVisitorId);

  /**
   * 보존 기간이 지난 비회원 요청을 지운다 — 파기 잡의 유일한 쓰기다.
   *
   * <p>회원 행은 대상이 아니다. 회원 요청 때 옮겨진 행은 방문자 칸이 비어 있어 원래 요청 시각이 오래돼도 걸리지 않는다.
   *
   * @return 지운 행 수
   */
  @Modifying
  @Query("delete from GuideRequest g where g.visitorId is not null and g.createdAt < :threshold")
  int deleteVisitorRequestsCreatedBefore(@Param("threshold") Instant threshold);
}
