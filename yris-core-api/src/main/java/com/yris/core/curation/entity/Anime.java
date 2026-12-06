package com.yris.core.curation.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 작품 축 한 행.
 *
 * <p>원본은 {@code yris_core}에 있고 쓰기 주체는 어드민이다 — core-api는 읽기만 한다. 큐레이션 도메인 패키지에 두는 이유는 이 서비스에서 작품을 읽는
 * 유일한 소비자가 큐레이션 서빙이기 때문이다.
 *
 * <p>TODO: 작품 축을 직접 서빙하는 스토리가 생기면 이 엔티티를 자기 도메인 패키지로 옮긴다.
 *
 * <p>게시 상태의 값 도메인이 {@link CurationSection}과 <strong>다르다</strong>({@code opened|closed} vs {@code
 * draft|published}) — 두 축은 별개 상태 머신이라 값을 공유하지 않는다.
 *
 * <p>커버는 <strong>S3 키를 그대로</strong> 든다. 절대 URL 조립은 서빙 시점에 서버가 1회 한다.
 */
@Entity
@Getter
@Table(name = "anime")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Anime {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  /**
   * 제목 번역 행 포인터 — 연관이 아니라 스칼라 {@code Long}이다.
   *
   * @see Translation 포인터로만 두는 이유
   */
  @Column(name = "title_translation_id")
  private Long titleTranslationId;

  @Column(name = "genre_code")
  private String genreCode;

  @Column(name = "total_episodes")
  private Integer totalEpisodes;

  @Column(name = "cover_asset_key")
  private String coverAssetKey;

  @Enumerated(EnumType.STRING)
  @Column(name = "publish_status")
  private AnimePublishStatus publishStatus;
}
