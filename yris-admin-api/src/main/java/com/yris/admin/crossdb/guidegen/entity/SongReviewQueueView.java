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
 * {@code contract.v_song_review_queue} — 한 작품의 곡 검수 행(곡 자산 + 등록 실패 항목) 1건.
 *
 * <p>두 가지가 한 뷰에 실린다 — 곡 자산 행({@code issue} 없음)과 카탈로그 미해석 줄({@code issue}에 사유). 미해석 줄은 회차 좌표가 없고 링크
 * 자리도 없다. 이 서버는 두 가지를 가르지 않고 전량을 통과시키며, 실패 행 표시·잔량 계수는 화면 몫이다(ARCH-FDH-141 §6 LD-2).
 *
 * <p>식별자 축은 {@code row_key}다 — 계약 개정(0162)이 동봉한 NULL 불가 불투명 행 키로, 두 가지 모두에 선다. {@code song_key}는 링크
 * 뷰와의 <strong>결합 키</strong>라 식별자가 못 된다 — 활성 물질화 delta의 fold 키여서 물질화 전 곡(수기 등재 직후 등)과 미해석 줄에서는
 * NULL이다(ARCH-FDH-141 §4).
 *
 * <p>종류·사유를 문자열로 다룬다 — 어휘의 소유자가 계약이라 값이 늘 수 있고, 닫힌 열거로 받으면 그 순간 정상 데이터를 읽다가 터진다({@link
 * SongLinkView}와 같은 규율).
 */
@Entity
@Immutable
@Table(name = "v_song_review_queue", schema = "contract")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SongReviewQueueView {

  @Id
  @Column(name = "row_key")
  private String rowKey;

  @Column(name = "anime_id", nullable = false)
  private Long animeId;

  @Column(name = "title", nullable = false)
  private String title;

  /** 곡 종류 — 자산 행은 계약 어휘({@code OP}·{@code ED}·{@code insert}), 미해석 줄은 소스 원 표기라 어휘 밖일 수 있다. */
  @Column(name = "kind")
  private String kind;

  @Column(name = "artist")
  private String artist;

  /** 첫 등장 통산 회차. 미해석 줄은 좌표가 없다 — 이 줄이 자산이 되지 못한 이유가 그것이다. */
  @Column(name = "start_ordinal")
  private Integer startOrdinal;

  /** 마지막 등장 통산 회차. 개방 범위(방영 중)면 자산 행에서도 비어 있다. */
  @Column(name = "end_ordinal")
  private Integer endOrdinal;

  /** 회차 범위 원 표기 — 파싱 결과({@code startOrdinal}·{@code endOrdinal})와의 대조 축이다. */
  @Column(name = "episode_range")
  private String episodeRange;

  @Column(name = "provenance", nullable = false)
  private String provenance;

  /** 등록 실패 사유. 값이 있으면 미해석 줄이고, 없으면 곡 자산 행이다. */
  @Column(name = "issue")
  private String issue;

  /** 수기 등재·교정자. 수집분과 미해석 줄은 비어 있다. */
  @Column(name = "actor_name")
  private String actorName;

  /** 링크 뷰와의 결합 키 — 활성 물질화 delta의 fold 키. 물질화 전 곡·미해석 줄은 NULL이다. */
  @Column(name = "song_key")
  private String songKey;
}
