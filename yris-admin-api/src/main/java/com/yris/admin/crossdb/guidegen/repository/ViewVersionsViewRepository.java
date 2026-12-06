package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.ViewVersionsView;
import com.yris.admin.crossdb.guidegen.entity.ViewVersionsViewId;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 판 목록 뷰 조회 — 「지금 무엇이 나가 있나」와 「무엇이 달라지나」에 답한다.
 *
 * <p><strong>본문을 언제 싣는지가 이 리포지토리의 설계축이다.</strong> 판마다 게시본 전문({@code payload})이 붙어 있어 판이 쌓인 뷰를 엔티티로
 * 전량 들면 한 경계에서 수 MB가 힙에 올라온다. 그래서 표를 채우는 조회는 <strong>프로젝션</strong>으로 본문을 빼고 읽고, 본문이 실제로 필요한 대조 모달만
 * 엔티티 두 건을 집는다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다 — 물려받으면 읽기 전용 뷰에 {@code save}·{@code
 * delete}가 열린다.
 */
public interface ViewVersionsViewRepository
    extends Repository<ViewVersionsView, ViewVersionsViewId> {

  /**
   * 한 경계에서 <strong>게시를 거친</strong> 판 전량 — 본문 없이, 늦게 나간 것부터.
   *
   * <p>정렬이 곧 산식이다. 뷰(언어·블록)마다 첫 행을 집으면 그것이 「현재 게시본」이다(ARCH-FDH-146 §6 D-2). 동시각을 판 번호로 끊는 것은 순서가
   * 실행마다 흔들리지 않게 하려는 것이다 — 한 트랜잭션에서 두 판이 같은 시각에 스탬프를 받는 경우가 원리적으로 가능하다.
   *
   * <p><strong>{@code is_active}·되돌리기 흔적을 술어에 넣지 않는다</strong>(SD-8). 판 축 조작은 이 화면 밖이고, 그 축의 값을 판정에
   * 섞으면 ARCH가 주지 않은 축을 이 슬라이스가 도입하게 된다. 되돌리기 직후 이 값이 실제로 나가는 판과 어긋나는 것은 <strong>알려진 한계</strong>이며
   * 여기서 보정하지 않는다(SPEC §8 9~11).
   */
  @Query(
      """
      select v.lang as lang,
             v.blockType as blockType,
             v.version as version,
             v.versionPublishedAt as versionPublishedAt
        from ViewVersionsView v
       where v.animeId = :animeId
         and v.boundaryN = :boundaryN
         and v.versionPublishedAt is not null
       order by v.lang, v.blockType, v.versionPublishedAt desc, v.version desc
      """)
  List<PublishedVersionRow> findPublishedVersions(
      @Param("animeId") long animeId, @Param("boundaryN") int boundaryN);

  /**
   * 대조 모달의 <strong>왼쪽</strong> — 그 뷰에서 가장 늦게 나간 판, 본문까지.
   *
   * <p>표의 「현재 게시본」과 같은 산식이어야 한다. 두 자리가 다른 판을 가리키면 어드민은 표에서 본 번호와 모달에서 읽은 본문이 짝이 아닌 채로 판단하게 된다.
   *
   * @return 한 번도 나간 적이 없으면 비어 있다 — 그 «없음»이 그대로 응답의 {@code null}이다(US-6.2)
   */
  @Query(
      """
      select v
        from ViewVersionsView v
       where v.animeId = :animeId
         and v.boundaryN = :boundaryN
         and v.lang = :lang
         and v.blockType = :blockType
         and v.versionPublishedAt is not null
       order by v.versionPublishedAt desc, v.version desc
       limit 1
      """)
  Optional<ViewVersionsView> findLatestPublished(
      @Param("animeId") long animeId,
      @Param("boundaryN") int boundaryN,
      @Param("lang") String lang,
      @Param("blockType") String blockType);

  /**
   * 대조 모달의 <strong>오른쪽</strong> — 지금 활성인 판, 본문까지.
   *
   * <p>여기서만 {@code is_active}를 본다. 「지금 유효한 산출은 무엇인가」가 정확히 그 포인터의 질문이기 때문이다 — 게시 축과 갈리는 것이 이 모달이 보여
   * 주려는 사실 그 자체다.
   */
  Optional<ViewVersionsView> findByAnimeIdAndBoundaryNAndLangAndBlockTypeAndActiveIsTrue(
      long animeId, int boundaryN, String lang, String blockType);

  /**
   * 한 뷰가 지나온 판 전량 — <strong>본문 없이</strong>, 최신 판부터.
   *
   * <p>블록 검수의 판 이력 카드가 읽는다. 판마다 본문 전문이 붙어 있어 목록에 실으면 판이 쌓인 뷰에서 응답이 수 MB가 되고, 뷰를 옮길 때마다·조작 뒤 재조회마다 그
   * 무게가 다시 오간다 — 그래서 목록은 판 행만 내고 고른 판만 {@link
   * #findByAnimeIdAndBoundaryNAndLangAndBlockTypeAndVersion} 로 읽는다.
   */
  @Query(
      """
      select v.version as version,
             v.active as active,
             v.status as status,
             v.createdAt as createdAt,
             v.versionPublishedAt as versionPublishedAt,
             v.adminEdited as adminEdited
        from ViewVersionsView v
       where v.animeId = :animeId
         and v.boundaryN = :boundaryN
         and v.lang = :lang
         and v.blockType = :blockType
       order by v.version desc
      """)
  List<VersionRow> findVersionRows(
      @Param("animeId") long animeId,
      @Param("boundaryN") int boundaryN,
      @Param("lang") String lang,
      @Param("blockType") String blockType);

  /**
   * 고른 판 하나 — 본문까지.
   *
   * @return 그 번호의 판이 없으면 비어 있다 — 그 «비어 있음»이 곧 부재 판정이다
   */
  Optional<ViewVersionsView> findByAnimeIdAndBoundaryNAndLangAndBlockTypeAndVersion(
      long animeId, int boundaryN, String lang, String blockType, int version);

  /**
   * 한 언어에서 물질화된 <strong>최대 경계</strong> — 검수 목록의 기본 착지다.
   *
   * <p>언어 안에서 센다. 두 언어의 물질화 진도가 갈릴 수 있고(원어가 먼저 서고 번역이 뒤따른다), 화면이 언어를 바꾸면 그 언어 기준으로 다시 받아야 «있지도 않은
   * 경계»로 착지하지 않는다. 필터(경계·미검수만)와 무관한 값이라 조건을 더 걸지 않는다.
   *
   * <p><strong>검수 큐가 아니라 이 표면에서 센다.</strong> 검수 큐는 활성 판 행마다 채점 지적을 찾는 하위 조회 둘을 달고 있어, 최대값 하나를 구하려
   * 해도 작품 전체 행만큼 그 조회가 돈다 — 채점 이력이 쌓인 작품에서 목록이 열리는 데 수 초가 걸렸다. 활성 판 조건을 걸면 두 표면의 행이 같으므로 답도 같다. 이
   * 표면은 지나간 판까지 싣는 전량이라 그 조건이 빠지면 안 된다.
   *
   * @return 그 언어에 뷰가 하나도 없으면 {@code null} — 화면은 그것을 «아직 만들어진 것이 없다»로 그린다
   */
  @Query(
      """
      select max(v.boundaryN)
        from ViewVersionsView v
       where v.animeId = :animeId
         and v.lang = :lang
         and v.active = true
      """)
  Integer findMaxActiveBoundary(@Param("animeId") long animeId, @Param("lang") String lang);

  /**
   * 그 작품에 <strong>한 번이라도 만들어진</strong> 블록 종류 전량 — 노출 설정의 「생성됨」 판정 재료.
   *
   * <p>블록마다 따로 묻지 않는다. 작품 하나당 질의 하나로 끝나고 결과가 블록 종류당 1행 이하라, 블록이 열 종이든 한 종이든 왕복 수가 같다.
   *
   * <p><strong>경계 회차도 언어도 걸지 않는다.</strong> 시즌별 요약처럼 특정 구간에만 서는 블록이 최신 경계에 없다는 이유로 잠기면, 어드민은 실제로
   * 만들어져 있는 블록을 고를 수 없게 된다. 어느 경계에서든 한 번이라도 섰으면 고를 수 있어야 한다.
   *
   * <p>상태로도 좁히지 않는다 — 검수 진척은 구성과 다른 축이라, 아직 승인되지 않은 블록도 구성에 담을 수 있다.
   *
   * <p><strong>검수 큐가 아니라 이 표면에서 읽는다</strong> — 이유는 {@link #findMaxActiveBoundary}와 같다. 활성 판 조건을 걸어
   * 두 표면의 행을 맞춘다.
   *
   * <p>반환 타입이 문자열인 것은 어휘의 소유자가 파이프라인이기 때문이다. 계약이 값을 하나 늘리는 순간 닫힌 열거로 역직렬화하는 쪽은 정상 데이터를 읽다가 터진다 — 어휘
   * 밖 값을 걸러 내는 것은 이 값을 쓰는 쪽의 몫이다.
   */
  @Query(
      """
      select distinct v.blockType
        from ViewVersionsView v
       where v.animeId = :animeId
         and v.active = true
      """)
  List<String> findDistinctActiveBlockTypes(@Param("animeId") long animeId);

  /**
   * 게시를 거친 판 한 줄 — 본문 없이 «어느 뷰의 몇 번 판이 언제 나갔나»만.
   *
   * <p>별칭이 곧 계약이다. JPQL 프로젝션이라 컬럼이 개명되면 네이티브 SQL처럼 실행 시점이 아니라 엔티티 매핑 한 곳에서 드러난다.
   */
  /**
   * 판 이력 한 줄 — 본문 없이 판 축의 사실만.
   *
   * <p>별칭이 곧 계약이다. JPQL 프로젝션이라 컬럼이 개명되면 엔티티 매핑 한 곳에서 드러난다.
   */
  interface VersionRow {

    int getVersion();

    /** 지금 나가는 판인가 — 활성 포인터와의 대조 산출값이다. */
    boolean getActive();

    String getStatus();

    /** 적재 시각. 판 축이 서기 전 산출은 {@code null}이다. */
    Instant getCreatedAt();

    /** 이 판이 게시로 마킹된 최초 시각. 한 번도 나간 적 없으면 {@code null}이다. */
    Instant getVersionPublishedAt();

    /** 사람이 직접 고친 판인가. */
    boolean getAdminEdited();
  }

  interface PublishedVersionRow {

    /** 뷰 언어. */
    String getLang();

    /** 블록 종류. */
    String getBlockType();

    /** 나간 판의 번호. */
    int getVersion();

    /** 그 판이 나간 시각 — 이 조회의 모수가 «비어 있지 않음»이라 여기서는 항상 값이 있다. */
    Instant getVersionPublishedAt();
  }
}
