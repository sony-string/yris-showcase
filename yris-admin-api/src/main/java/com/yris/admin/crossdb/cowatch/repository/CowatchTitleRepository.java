package com.yris.admin.crossdb.cowatch.repository;

import com.yris.admin.crossdb.cowatch.entity.CowatchTitle;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_cowatch.cowatch_title} 접근. 배선은 {@code CowatchJpaConfig}가 준다.
 *
 * <p>「지운 작품」은 없는 작품과 같다 — 조회 메서드가 전부 {@code deleted_at IS NULL}을 건다(FR-9).
 */
public interface CowatchTitleRepository extends JpaRepository<CowatchTitle, Long> {

  /**
   * 모든 쓰기의 첫걸음 — 작품 행을 잠근다(LD-2). 대기 상한을 두지 않는다.
   *
   * <p>잠근 뒤 붙은 작품 목록·칸 상태·쓰이는 ID를 다시 본다. 외부 호출 몇 초 사이에 들어온 수동 쓰기가 이 잠금 뒤에 줄을 서서 병합이 그 위에 합친다.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select t from CowatchTitle t where t.id = :id and t.deletedAt is null")
  Optional<CowatchTitle> findByIdForUpdate(@Param("id") long id);

  @Query("select t from CowatchTitle t where t.id = :id and t.deletedAt is null")
  Optional<CowatchTitle> findLive(@Param("id") long id);

  /** 같은 종류·TMDB 번호의 지우지 않은 작품 — 종류가 다르면 같은 번호여도 다른 작품이다(SD-32). */
  @Query(
      "select t from CowatchTitle t"
          + " where t.kind = :kind and t.tmdbId = :tmdbId and t.deletedAt is null")
  Optional<CowatchTitle> findLiveByKindAndTmdbId(
      @Param("kind") TitleKind kind, @Param("tmdbId") long tmdbId);

  /** 그 TMDB 번호들을 쓰는 지우지 않은 작품 — 종류는 가리지 않는다. 호출부가 (종류, 번호) 짝으로 맞춘다. */
  @Query("select t from CowatchTitle t where t.tmdbId in :tmdbIds and t.deletedAt is null")
  List<CowatchTitle> findLiveByTmdbIds(@Param("tmdbIds") Collection<Long> tmdbIds);

  /** 목록의 모수 — 작품 수십이라 전부 읽어 서버가 상태를 계산하고 거른다(§3.3, ARCH §2). */
  @Query("select t from CowatchTitle t where t.deletedAt is null")
  List<CowatchTitle> findAllLive();

  /** 검색어 정규화 — cowatch-api 조회와 같은 DB 함수를 부른다(SD-27). */
  @Query(value = "select cowatch_search_norm(cast(:text as text))", nativeQuery = true)
  String normalize(@Param("text") String text);

  /** 정규화한 작품명 한·영에 부분 일치하는 지우지 않은 작품. 순서는 호출부가 정한다. */
  @Query(
      value =
          """
          select id from cowatch_title
           where deleted_at is null
             and (position(cast(:norm as text) in coalesce(cowatch_search_norm(title_ko), '')) > 0
               or position(cast(:norm as text) in coalesce(cowatch_search_norm(title_en), '')) > 0)
          """,
      nativeQuery = true)
  List<Long> findLiveIdsMatching(@Param("norm") String normalizedQuery);

  /**
   * 넷플릭스 작품명이 TMDB 작품명 한·영 어느 쪽과 정규화 뒤 같은가(SD-18).
   *
   * <p>넷플릭스 제목은 계산에만 쓰고 어디에도 남기지 않는다(NFR-2). 정규화를 Java로 다시 짜지 않는 것은 규칙이 두 벌이 되기 때문이다.
   */
  @Query(
      value =
          """
          select coalesce(cowatch_search_norm(cast(:candidate as text))
                            in (cowatch_search_norm(cast(:ko as text)),
                                cowatch_search_norm(cast(:en as text))), false)
          """,
      nativeQuery = true)
  boolean sameNormalizedTitle(
      @Param("candidate") String candidate, @Param("ko") String ko, @Param("en") String en);

  /**
   * TVING 작품명이 정규화 뒤 TMDB 작품명 한·영 하나로 시작하는가(SPEC-FDH-409-admin §5.6) — TVING은 시즌마다 작품이 따로라 이름 뒤에 시즌
   * 이름이 붙는다(「주술회전 2기 : 회옥 · 옥절」).
   *
   * <p>TVING 제목은 계산에만 쓰고 어디에도 남기지 않는다(NFR-3). 정규화해 빈 TMDB 이름은 견주지 않는다.
   */
  @Query(
      value =
          """
          select coalesce(
                   (cowatch_search_norm(cast(:ko as text)) <> ''
                    and starts_with(cowatch_search_norm(cast(:candidate as text)),
                                    cowatch_search_norm(cast(:ko as text))))
                   or (cowatch_search_norm(cast(:en as text)) <> ''
                       and starts_with(cowatch_search_norm(cast(:candidate as text)),
                                       cowatch_search_norm(cast(:en as text)))),
                   false)
          """,
      nativeQuery = true)
  boolean startsWithNormalizedTitle(
      @Param("candidate") String candidate, @Param("ko") String ko, @Param("en") String en);
}
