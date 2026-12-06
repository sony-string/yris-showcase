package com.yris.admin.crossdb.guidegen.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code contract.v_anime_season_axis} — 작품의 시즌 구성(처리된 회차 축).
 *
 * <p><strong>모수가 파이프라인 처리분이다.</strong> 수집 축에는 위키가 아는 전 시즌이 실리지만(원피스 실측 1,173행) 이 표면은 처리에 성공한 회차만
 * 묶는다 — 자막 매핑 탭이 이 표면의 통산 구간 합집합으로 회차 축을 세우는 근거다(PRD FR-1의 「처리 대상 회차 축」과 일치).
 *
 * <p><strong>컬럼을 전부 매핑하지 않는다.</strong> 시즌 번호·시즌 내 구간·canon/filler 수는 시즌 구성을 그리는 화면의 재료다 — 자막 매핑 탭이
 * 묻는 것은 통산 구간({@code first_ordinal}~{@code last_ordinal})뿐이다.
 *
 * <p>{@code @Immutable}·{@code @Id} 규율의 근거는 {@link OnboardingRegistrationView}에 있다.
 */
@Entity
@Immutable
@Table(name = "v_anime_season_axis", schema = "contract")
@IdClass(AnimeSeasonAxisViewId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AnimeSeasonAxisView {

  @Id
  @Column(name = "anime_id")
  private Long animeId;

  /**
   * 그 시즌 묶음의 통산 구간 시작.
   *
   * <p>키의 둘째 축이다 — {@code season}은 NULL 가능이라(시즌 보간 실패분 묶음) 키로 못 쓴다. 시즌별 통산 구간은 겹치지 않아 이 값이 작품 안에서
   * 유일한데, 그 유일성은 계약에 선언되지 않은 관행적 사실이다(SPEC §5 잔여 위험 — 이 기능은 구간 값만 읽어 합집합 산출의 실해가 작다).
   */
  @Id
  @Column(name = "first_ordinal")
  private Integer firstOrdinal;

  /** 그 시즌 묶음의 통산 구간 끝. */
  @Column(name = "last_ordinal", nullable = false)
  private Integer lastOrdinal;
}
