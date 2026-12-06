package com.yris.core.animelike.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 작품 좋아요 한 건 — 회원 칸과 방문자 칸 중 정확히 하나가 찬다.
 *
 * <p>가이드 요청({@code GuideRequest})과 같은 모양이다. 생성 메서드를 두지 않는다 — 넣기는 부분 유일 인덱스를 중재자로 쓰는 네이티브 upsert 만
 * 하고, 엔티티는 저장소의 삭제·존재 질의가 타는 매핑으로만 쓴다. 작품·계정은 다른 도메인이라 스칼라 번호로 든다.
 */
@Entity
@Table(name = "anime_like")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AnimeLike {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "anime_id", nullable = false)
  private Long animeId;

  @Column(name = "user_id")
  private Long userId;

  @Column(name = "visitor_id")
  private UUID visitorId;

  /** 누른 시각 — 어뷰징 되돌리기의 기준. 원천은 DB {@code DEFAULT now()}다. */
  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;
}
