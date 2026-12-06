package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_core.episode_block_override} — 그 회차만의 예외 구성.
 *
 * <p><strong>이 행의 있음/없음이 곧 그 회차의 상태다</strong>: 있으면 「직접 설정됨」, 없으면 「상속 중」이다. 그래서 상속 여부를 담는 컬럼이 없고, 상속
 * 복귀는 이 행의 삭제다(항목은 연쇄로 함께 사라진다).
 *
 * <p><strong>회차 구성은 작품 구성을 통째로 대신한다</strong> — 두 층을 합치지 않는다. 그래서 이 층은 순서를 스스로 갖고, 항목이 0개인 회차 구성은
 * 「작품 기본을 따른다」가 아니라 「아무 블록도 세우지 않는다」다.
 *
 * <p>연관을 두지 않는 이유는 {@link AnimeBlockLayout}과 같다.
 */
@Entity
@Table(name = "episode_block_override")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EpisodeBlockOverride {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  /** 회차당 하나뿐이다 — 둘이면 「직접 설정됨」의 값이 무엇인지가 모호해진다. */
  @Column(name = "episode_id", updatable = false)
  private Long episodeId;

  /** 마지막 반영 시각. 매핑이 {@link AnimeBlockLayout#getUpdatedAt()}과 같은 이유로 같은 모양이다. */
  @Column(name = "updated_at", insertable = false)
  private Instant updatedAt;

  private EpisodeBlockOverride(Long episodeId) {
    this.episodeId = episodeId;
  }

  /** 상속 중이던 회차를 직접 설정으로 전환한다 — 반영이 이어서 항목을 채운다. */
  public static EpisodeBlockOverride of(long episodeId) {
    return new EpisodeBlockOverride(episodeId);
  }

  public void markPublished(Instant publishedAt) {
    this.updatedAt = publishedAt;
  }
}
