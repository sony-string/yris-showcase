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
 * {@code contract.v_episode_plot_basis} — 회차 축 전량과 각 회차의 줄거리 원천 판정.
 *
 * <p>판정의 정본은 파이프라인 판정 장부이고 어드민은 그 규칙을 다시 계산하지 않는다. 판정이 없는 회차는 원천 열 셋이 비어 있다 — 그 회차가 위키 원천인지(수집이
 * 끝났다) 아직 정해지지 않았는지는 수집 상태로 가른다.
 *
 * <p><strong>컬럼을 전부 매핑하지 않는다.</strong> 시즌 좌표({@code season}·{@code in_season_no})는 회차 목록이 쓰지 않는다 —
 * 회차는 통산 번호로 보인다(잡 실행의 회차 범위와 같은 축).
 *
 * <p>{@code @Immutable}·{@code @Id} 규율의 근거는 {@link OnboardingRegistrationView}에 있다. 키 두 값은 회차 축의 기본
 * 키라 뷰 안에서 유일하다.
 */
@Entity
@Immutable
@Table(name = "v_episode_plot_basis", schema = "contract")
@IdClass(EpisodePlotBasisViewId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EpisodePlotBasisView {

  @Id
  @Column(name = "anime_id")
  private Long animeId;

  /** 통산 회차. */
  @Id
  @Column(name = "episode_ordinal")
  private Integer episodeOrdinal;

  /** 수집 상태 — {@code pending|collecting|success|failed|empty_plot}. 계약이 값을 늘릴 수 있어 문자열로 나른다. */
  @Column(name = "collection_status", nullable = false)
  private String collectionStatus;

  /** 줄거리 원천 판정 — {@code wiki|subtitle}. 판정이 없으면 비어 있다. */
  @Column(name = "basis")
  private String basis;

  /** 판정 사유(예: {@code thin_wiki_plot}). 판정이 없으면 비어 있다. */
  @Column(name = "reason")
  private String reason;

  /** 판정 당시 위키 줄거리 영어 글자 수. 판정이 없으면 비어 있다. */
  @Column(name = "wiki_english_chars")
  private Integer wikiEnglishChars;
}
