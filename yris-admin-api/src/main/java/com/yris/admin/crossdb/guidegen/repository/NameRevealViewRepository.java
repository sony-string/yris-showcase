package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.OnboardingRegistrationView;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 공개 회차 탭의 이름 줄 조회 — 네이티브 조회 + 인터페이스 프로젝션으로 읽는다. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>이름 줄을 엔티티로 매핑하지 않는다. 목록은 줄을 묶음으로 모아 정렬·쪽 끊기까지 SQL이 끝낸 한 행이고, 상세는 같은 줄의 일부 열만 읽는다 — 엔티티는 그 어느
 * 모양도 아니다. 도메인 타입이 등록 설정 뷰인 것은 저장소 마커가 엔티티 하나를 요구하기 때문이고, 조회가 그 엔티티를 만들어 내지는 않는다(대시보드 조회와 같다).
 *
 * <p>선택 조건은 {@code NULL}로 넘기지 않는다 — 종류는 배열 리터럴, 검색어는 «전부 매치» 패턴 {@code %}로 «거름 없음»을 나타낸다. 타입 없는
 * {@code NULL} 바인딩은 드라이버가 인자 타입을 정하지 못하는 자리가 있다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다 — 물려받으면 읽기 전용 뷰에 {@code save}·{@code
 * delete}가 열린다.
 */
public interface NameRevealViewRepository extends Repository<OnboardingRegistrationView, Long> {

  /**
   * 목록 한 쪽 — 거르기·묶기·정렬·쪽 끊기를 SQL이 한다.
   *
   * @param kinds 고른 종류 칸의 줄 종류 배열 리터럴
   * @param pattern 검색 패턴(와일드카드 이스케이프 완료). 거름이 없으면 {@code %}
   * @param offset 0부터 센 건너뛸 묶음 수
   */
  @Query(value = ContractViewSql.NAME_REVEAL_GROUP_PAGE_SELECT, nativeQuery = true)
  List<GroupRow> findGroupPage(
      @Param("animeId") long animeId,
      @Param("kinds") String kinds,
      @Param("pattern") String pattern,
      @Param("limit") int limit,
      @Param("offset") long offset);

  /**
   * 종류 칸별 묶음 수 — 집계 한 행(묶음이 없어도 값이 0인 행이 온다).
   *
   * @param personKinds 인물 칸의 줄 종류 배열 리터럴
   * @param abilityBattleKinds 능력·전투 칸의 줄 종류 배열 리터럴
   * @param pattern 목록 쪽과 같은 검색 패턴
   */
  @Query(value = ContractViewSql.NAME_REVEAL_KIND_COUNT_SELECT, nativeQuery = true)
  KindCountRow countGroupsByKind(
      @Param("animeId") long animeId,
      @Param("personKinds") String personKinds,
      @Param("abilityBattleKinds") String abilityBattleKinds,
      @Param("pattern") String pattern);

  /** 묶음 하나의 요약 — 목록 한 행과 같은 산식. 줄이 없으면 비어 있다. */
  @Query(value = ContractViewSql.NAME_REVEAL_GROUP_SUMMARY_SELECT, nativeQuery = true)
  Optional<GroupRow> findGroup(@Param("animeId") long animeId, @Param("groupKey") String groupKey);

  /** 묶음 하나의 줄 전부 — 상세 순서. */
  @Query(value = ContractViewSql.NAME_REVEAL_GROUP_ROWS_SELECT, nativeQuery = true)
  List<NameRow> findGroupRows(@Param("animeId") long animeId, @Param("groupKey") String groupKey);

  /** 묶음 한 행 — 이름 줄을 묶음 키로 모은 값. 배열 열은 JSON 원문이다. */
  interface GroupRow {

    String getGroupKey();

    /** 상세 순서 첫 줄의 종류. */
    String getKind();

    String getNameKo();

    String getNameEn();

    long getSurfaceCount();

    /** 묶음 안 서로 다른 (판, 표기) 쌍의 수. */
    int getMaskedCount();

    Integer getFirstAppearance();

    /** 상세 순서 첫 줄의 공개 회차. {@code null}은 끝까지 가림이다. */
    Integer getRevealStart();

    boolean getRevealUniform();

    boolean getLaterThanFirst();

    boolean getPinned();

    String getLastHumanActor();

    Instant getLastHumanAt();

    boolean getRecheck();

    /** 다시 확인 줄의 늘어난 표기 JSON 배열 원문. 다시 확인 줄이 없으면 {@code null}이다. */
    String getRecheckSurfaces();

    Integer getRecheckReleasedRevealStart();

    boolean getMaskPending();
  }

  /** 종류 칸별 묶음 수 한 행. */
  interface KindCountRow {

    long getPerson();

    long getAbilityBattle();
  }

  /** 이름 줄 한 행 — 배열 열은 JSON 원문이다. */
  interface NameRow {

    String getNameKey();

    String getKind();

    String getRole();

    String getSource();

    String getSurfaces();

    String getDisplayKo();

    Integer getRevealStart();

    String getBasis();

    boolean getPinned();

    String getLastHumanActor();

    Instant getLastHumanAt();

    boolean getRecheck();

    String getRecheckSurfaces();

    Integer getRecheckReleasedRevealStart();

    int getMaskedCount();

    boolean getMaskPending();
  }
}
