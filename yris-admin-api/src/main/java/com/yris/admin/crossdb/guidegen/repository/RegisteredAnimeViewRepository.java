package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.OnboardingRegistrationView;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 등록 작품 한 줄 — 뷰 셋을 <strong>한 쿼리</strong>로 합쳐 읽는다. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>엔티티 그래프가 아니라 네이티브 쿼리 + 인터페이스 프로젝션인 이유: 세 뷰의 {@code LEFT JOIN}, 표시명 폴백 {@code COALESCE}, 그 식으로
 * 정렬하는 것까지가 SQL의 자연 표현이고, 읽기 전용 표면에 그것 말고 필요한 것이 없다.
 *
 * <p><strong>목록과 발주 검증이 같은 SQL 본문을 쓴다</strong>({@link ContractViewSql#REGISTERED_ANIME_SELECT}).
 * 조회를 두 벌 두면 화면이 실행 가능하다고 그린 작품을 서버가 거절하는 어긋남이 생기고, 어느 쪽이 참인지 사람이 알 수 없다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속하는 것은 이 표면에 필요한 것이 조회뿐이기 때문이다 — CRUD를
 * 물려받으면 읽기 전용 뷰에 {@code save}·{@code delete}가 열린다.
 */
public interface RegisteredAnimeViewRepository
    extends Repository<OnboardingRegistrationView, Long> {

  /** 등록 작품 전량 — 파라미터도 페이징도 없다. 폼이 조회 하나로 서고, 목록 거르기는 화면이 한다. */
  @Query(
      value = ContractViewSql.REGISTERED_ANIME_SELECT + ContractViewSql.REGISTERED_ANIME_ORDER,
      nativeQuery = true)
  List<RegisteredAnimeRow> findAllRegistered();

  /**
   * 발주 검증 재료 한 줄.
   *
   * <p>목록과 <strong>같은 조회</strong>를 작품 하나로 좁힌 것이다. 행이 없으면 «등록 목록에 없는 작품»이고, 그것이 곧 부재 판정이다 — 적격 판정의
   * 전제라 순서상 가장 앞에 온다.
   */
  @Query(
      value = ContractViewSql.REGISTERED_ANIME_SELECT + " WHERE r.anime_id = :animeId",
      nativeQuery = true)
  Optional<RegisteredAnimeRow> findRegistered(@Param("animeId") long animeId);

  /**
   * 열린 원천 사실 명령 수 — 「사실만 반영」 발주 검사의 재료.
   *
   * <p>사실 목록 요약의 대기 수와 <strong>같은 조건 조각</strong>이다. 둘이 갈리면 화면이 «대기 0건»이라 발주 버튼을 닫았는데 서버는 받거나 그 반대가
   * 된다. 소화 실패 기록이 있는 명령도 센다 — 파이프라인이 다시 시도한다.
   */
  @Query(value = ContractViewSql.OPEN_SOURCE_FACT_COMMAND_COUNT, nativeQuery = true)
  long countOpenSourceFactCommands(@Param("animeId") long animeId);

  /**
   * 작품 관리 목록 한 묶음의 등록 재료·표시명 — 이미 자른 식별자로만 읽는다(ARCH-FDH-135 §6 D-8).
   *
   * <p>등록 설정이 없는 작품은 행이 없다. 빈 묶음은 부르는 쪽이 묻지 않는다.
   */
  @Query(value = ContractViewSql.ANIME_MANAGE_FACTS_SELECT, nativeQuery = true)
  List<ManageFactsRow> findManageFacts(@Param("animeIds") Collection<Long> animeIds);

  /** 작품 관리 검색 — 커서 아래 제목 네 축 부분일치 작품 식별자, 내림차순 {@code limit}개까지. 패턴은 이스케이프를 마친 소문자 {@code %…%}다. */
  @Query(value = ContractViewSql.ANIME_MANAGE_TITLE_MATCH, nativeQuery = true)
  List<Long> findAnimeIdsByTitle(
      @Param("titlePattern") String titlePattern,
      @Param("cursor") long cursor,
      @Param("limit") int limit);

  /** 작품 관리 목록 한 행의 등록 쪽 사실. 별칭 규칙은 {@link RegisteredAnimeRow}와 같다. */
  interface ManageFactsRow {

    long getAnimeId();

    String getDisplayTitle();

    boolean getWithdrawn();

    boolean getWikiEntrypointMissing();

    boolean getBlockSelectionEmpty();
  }

  /**
   * 조회 한 행 — 별칭이 곧 계약이다.
   *
   * <p>프로젝션은 속성명을 밑줄 이름으로 되돌려 튜플에서 찾으므로, SQL 별칭이 {@code snake_case}여야 매칭이 성립한다. 값 자체의 뜻은 계약 뷰의 컬럼
   * 설명이 정본이고 여기서 재서술하지 않는다.
   */
  interface RegisteredAnimeRow {

    long getAnimeId();

    /** 표시명 — 조립식이 폴백까지 처리하므로 비어 있는 경우가 없다. */
    String getDisplayTitle();

    boolean getWithdrawn();

    /** 결손 사유 판정 재료. 서버가 이 둘을 사유 배열로 접는다. */
    boolean getWikiEntrypointMissing();

    boolean getBlockSelectionEmpty();

    boolean getHasActiveJob();

    /** 진행 총합. {@code null}이면 성공 이력이 없어 증분 시작 상한이 1이다. */
    Integer getProgressedThrough();

    Integer getRequestedStart();

    Integer getRequestedEnd();
  }
}
