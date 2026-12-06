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
 * {@code yris_core.anime_block_layout} — 한 작품의 모든 회차가 기본으로 따르는 노출 구성.
 *
 * <p><strong>이 행은 사용자에게 나가고 있는 구성만 담는다.</strong> 편집 중인 구성을 담을 자리가 없다 — 어드민 화면의 편집본은 브라우저에 있고 반영 요청
 * 본문으로만 서버에 닿는다. 그래서 이 표에 쓰는 경로가 「반영」 하나뿐이다.
 *
 * <p><strong>항목으로 나가는 연관을 두지 않는다.</strong> 반영이 전량 교체(항목 전부 삭제 후 삽입)라 {@code cascade}·{@code
 * orphanRemoval}에 맡기면 삭제와 삽입의 flush 순서를 Hibernate가 정한다. 삽입이 먼저 나가는 순간 옛 행과 새 행이 한 문장 안에 공존해 순서 유일
 * 제약에 걸린다 — 그 순서는 코드가 직접 쥔다.
 *
 * <p>작품으로 나가는 연관도 두지 않는다. 어드민은 이 축에서 작품의 <em>내용</em>을 읽지 않고 식별자로 걸기만 한다.
 */
@Entity
@Table(name = "anime_block_layout")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AnimeBlockLayout {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  /** 작품당 하나뿐이다 — 데이터베이스의 유일 제약이 그것을 진다. */
  @Column(name = "anime_id", updatable = false)
  private Long animeId;

  /**
   * 마지막 반영 시각 — 「편집한 시각」이 아니다.
   *
   * <p>{@code insertable = false}가 선택이 아니다: 이 컬럼의 INSERT 시점 원천은 데이터베이스의 기본값인데, 평범하게 매핑하면 Hibernate가
   * INSERT에 컬럼을 실으면서 NULL을 보내 {@code NOT NULL} 위반으로 터진다. 갱신은 열어 둔다 — PostgreSQL에 UPDATE 자동 갱신이 없어
   * 값을 실제로 쓰는 주체가 있어야 한다.
   */
  @Column(name = "updated_at", insertable = false)
  private Instant updatedAt;

  private AnimeBlockLayout(Long animeId) {
    this.animeId = animeId;
  }

  /** 항목 없는 구성 — 반영이 이어서 항목을 채운다. */
  public static AnimeBlockLayout of(long animeId) {
    return new AnimeBlockLayout(animeId);
  }

  /** 이 층이 방금 사용자에게 나가기 시작했다고 표시한다. */
  public void markPublished(Instant publishedAt) {
    this.updatedAt = publishedAt;
  }
}
