package com.yris.admin.crossdb.guidegen.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code contract.v_anime_meta} — 작품 제목 4축의 <strong>읽기 표면</strong>.
 *
 * <p>어드민 화면이 쓰는 작품 표시명이 여기서 나온다. 표시명은 저장된 컬럼이 아니라 «한국어 → 로마자 → 영문 → 원제 → 식별자» 순으로 처음 확보된 값을 고르는
 * 조립식이고, 그 식의 정본은 조회 쿼리 쪽에 있다({@link
 * com.yris.admin.crossdb.guidegen.repository.ContractViewSql#DISPLAY_TITLE_EXPRESSION}) — 목록·검색·정렬이
 * 같은 식 하나를 쓰지 않으면 화면끼리 다른 이름을 말한다.
 *
 * <p><strong>이 뷰의 행 단위는 두 종류다</strong>: 작품 대표 행({@code episode_ordinal}이 {@code null})과 회차 행. 그래서
 * {@code anime_id}는 <strong>대표 행만 모았을 때에만</strong> 유일하다 — 회차가 적재된 작품은 회차 수만큼 행이 더 있다. 이 엔티티로 읽는 범위를
 * 대표 행으로 좁히는 것이 {@code @Id} 가정을 참으로 만드는 조건이고, 그래서 리포지토리 조회가 그 조건을 항상 건다({@link
 * com.yris.admin.crossdb.guidegen.repository.AnimeMetaViewRepository}). 범위를 넓히면 1차 캐시가 대표 행과 회차 행을
 * 한 식별자 아래로 합쳐 <strong>결과만 조용히 틀어진다</strong>.
 *
 * <p>{@code @Immutable}·{@code @Id} 규율의 근거는 {@link OnboardingRegistrationView}에 있다 — 같은 이유로 같은 규율이
 * 적용된다.
 */
@Entity
@Immutable
@Table(name = "v_anime_meta", schema = "contract")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AnimeMetaView {

  @Id
  @Column(name = "anime_id")
  private Long animeId;

  /**
   * 회차 번호 — 값이 있으면 회차 행, 비어 있으면 작품 대표 행이다.
   *
   * <p>대표 행만 읽는데도 매핑하는 이유는 <strong>그 조건을 쿼리로 걸어야</strong> 하기 때문이다. 이 컬럼이 없으면 두 행 종류를 가릴 수단이 사라진다.
   */
  @Column(name = "episode_ordinal")
  private Integer episodeOrdinal;

  @Column(name = "title_ko")
  private String titleKo;

  /**
   * 한국어 제목의 수집 방식 — 자동 수집인가 수기 교정인가.
   *
   * <p><strong>제목 4축 중 이 값만 유래를 갖는다.</strong> 계약이 수기 교정으로 받는 작품 축 칸이 한국어 하나뿐이라, 나머지 3축에는 «사람이
   * 고쳤는가»를 적을 자리 자체가 없다. 화면이 한국어에만 수집 방식을 붙이는 것이 그 사실의 반영이다.
   *
   * <p>닫힌 열거로 받지 않는다 — 계약이 어휘를 늘려도 조회가 서야 한다.
   */
  @Column(name = "title_ko_provenance")
  private String titleKoProvenance;

  /**
   * 한국어 제목 미확보 여부 — 저장된 컬럼이 아니라 계약이 그 자리에서 계산한 값이다.
   *
   * <p>교정 즉시 해소되므로 잔량이 낡지 않는다. <strong>회차 행에도 실리지만 그 값은 회차가 아니라 작품의 사실</strong>이라, 잔량을 셀 때 회차 행까지
   * 세면 회차 수만큼 부풀어 오른다.
   */
  @Column(name = "title_ko_missing", nullable = false)
  private boolean titleKoMissing;

  @Column(name = "title_romaji")
  private String titleRomaji;

  @Column(name = "title_english")
  private String titleEnglish;

  /** 일본어 원제. 표시명 폴백의 마지막 제목 축이고, 이것마저 없으면 식별자 문자열로 접힌다. */
  @Column(name = "title_native")
  private String titleNative;

  /**
   * 회차 영어 제목 — <strong>대표 행에서는 항상 {@code null}</strong>이다.
   *
   * <p>아래 회차 축 네 컬럼은 이 엔티티로 <strong>읽으려고</strong> 매핑한 것이 아니다. 회차 행은 여전히 엔티티로 받지 않는다 — {@code
   * anime_id} 하나로는 식별되지 않기 때문이다. 매핑하는 이유는 회차 행 조회를 <strong>JPQL 프로젝션</strong>으로 쓰기 위해서다: JPQL은 매핑된
   * 이름만 참조할 수 있어, 이 네 칸이 없으면 그 조회가 네이티브 SQL로 내려갈 수밖에 없다({@link
   * com.yris.admin.crossdb.guidegen.repository.AnimeMetaViewRepository#findEpisodeRows}).
   */
  @Column(name = "episode_title_en")
  private String episodeTitleEn;

  /** 회차 영어 제목의 수집 방식. 닫힌 열거로 받지 않는 이유는 {@link #titleKoProvenance}와 같다. */
  @Column(name = "episode_title_en_provenance")
  private String episodeTitleEnProvenance;

  /** 회차 한국어 제목. 대표 행에서는 항상 {@code null}이다. */
  @Column(name = "episode_title_ko")
  private String episodeTitleKo;

  /** 회차 한국어 제목의 수집 방식. */
  @Column(name = "episode_title_ko_provenance")
  private String episodeTitleKoProvenance;
}
