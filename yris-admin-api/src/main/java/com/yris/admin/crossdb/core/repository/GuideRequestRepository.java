package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.AnimePublishStatus;
import com.yris.admin.crossdb.core.entity.GuideRequest;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_core.guide_request} 읽기 — 작품별 요청 수 집계와 그 작품들의 표시 재료.
 *
 * <p>{@code Repository} 마커만 상속한다. 요청 행을 넣고 지우는 주체는 core-api라 어드민에 쓰기 메서드가 열릴 이유가 없다.
 */
public interface GuideRequestRepository extends Repository<GuideRequest, Long> {

  /**
   * 작품별 요청 수 — 요청이 한 건이라도 있는 작품만 나온다.
   *
   * <p>회원·비회원 수를 같은 묶음에서 센다. 회원 칸과 방문자 칸은 정확히 하나만 채워지므로 두 수의 합이 언제나 전체 수다. 정렬은 상태 판정 뒤에 서비스가 한다.
   *
   * <p>탈퇴한 회원의 요청은 세지 않는다. 회원 행은 계정이 물리 삭제될 때 함께 지워지지만, 탈퇴는 계정 행에 시각만 찍고 남기므로 그 사이의 행은 표에 그대로 있다.
   * 탈퇴한 사람의 수요를 살아 있는 수요로 세지 않으려는 것이고, 그 작품의 요청이 모두 그런 행이면 작품도 목록에서 빠진다.
   */
  @Query(
      """
      select r.animeId         as animeId,
             count(r)          as totalCount,
             count(r.userId)   as memberCount,
             count(r.visitorId) as visitorCount,
             max(r.createdAt)  as lastRequestedAt
        from GuideRequest r
        left join User u on u.id = r.userId
       where r.userId is null
          or u.deletedAt is null
       group by r.animeId
      """)
  List<RequestCountRow> countByAnime();

  /**
   * 주어진 작품들의 한국어 제목·커버 키·첫 공개 회차.
   *
   * <p>첫 공개 회차는 «공개된 회차 중 가장 앞선 통산 번호»다. 사용자 웹이 볼 수 있는 가이드가 있는지 가르는 재료이고, 게시 상한과 견주는 것은 서비스 몫이다. 공개
   * 회차가 없으면 {@code null}이다.
   */
  @Query(
      """
      select a.id             as animeId,
             t.koText         as titleKo,
             a.coverAssetKey  as coverAssetKey,
             (select min(e.absoluteNumber)
                from Episode e
               where e.animeId = a.id
                 and e.publishStatus = :opened) as firstOpenedAbsoluteNumber
        from Anime a
        left join Translation t on t.id = a.titleTranslationId
       where a.id in :animeIds
      """)
  List<AnimeSummaryRow> findAnimeSummaries(
      @Param("animeIds") Collection<Long> animeIds, @Param("opened") AnimePublishStatus opened);

  /** 작품 하나의 요청 수 한 줄. */
  interface RequestCountRow {

    long getAnimeId();

    long getTotalCount();

    long getMemberCount();

    long getVisitorCount();

    Instant getLastRequestedAt();
  }

  /** 요청 목록 한 줄의 작품 쪽 재료. */
  interface AnimeSummaryRow {

    long getAnimeId();

    /** 한국어 제목. 번역 행의 그 칸이 비었으면 {@code null}. */
    String getTitleKo();

    /** 커버 저장 키. 커버가 없으면 {@code null}. */
    String getCoverAssetKey();

    /** 공개된 회차 중 가장 앞선 통산 번호. 공개 회차가 없으면 {@code null}. */
    Integer getFirstOpenedAbsoluteNumber();
  }
}
